package com.zerofoundry.zeroconverter.data

import android.content.Context
import android.os.Build
import android.os.Environment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class TrashEntry(
    val id: String,
    val originalPath: String,
    val originalName: String,
    val trashedPath: String,
    val sizeBytes: Long,
    val trashedAtMs: Long,
)

/**
 * Safe Trash store replacing Windows Recycle Bin (`Documents/ZeroConverter/.Trash`).
 * Originals moved here can be restored to their original location or permanently emptied.
 */
class SafeTrashManager(
    private val trashDir: File,
    private val canWriteOverride: (() -> Boolean)? = null,
) {

    private val indexFile: File
        get() = File(trashDir, INDEX_FILE)

    @Synchronized
    fun moveToTrash(source: File): TrashEntry? = try {
        if (!source.isFile || !canWriteTrashDir()) {
            null
        } else {
            val id = UUID.randomUUID().toString()
            val sizeBytes = source.length()
            val dest = File(trashDir, "${id}_${source.name}")
            val moved = source.renameTo(dest) || runCatching {
                source.copyTo(dest, overwrite = true)
                source.delete()
            }.getOrDefault(false)

            if (!moved || !dest.isFile) {
                null
            } else {
                val entry = TrashEntry(
                    id = id,
                    originalPath = source.absolutePath,
                    originalName = source.name,
                    trashedPath = dest.absolutePath,
                    sizeBytes = sizeBytes,
                    trashedAtMs = System.currentTimeMillis(),
                )
                val entries = loadIndex().toMutableList()
                entries.add(0, entry)
                saveIndex(entries)
                notifyChanged()
                entry
            }
        }
    } catch (_: Exception) {
        null
    }

    /**
     * Moves [originalFile] into `.Trash` strictly when [keepOriginal] is false and
     * [outputFile] exists on disk with size > 0 bytes.
     */
    fun trashOriginalIfVerified(
        outputFile: File?,
        originalFile: File?,
        keepOriginal: Boolean,
    ): Boolean {
        if (keepOriginal) return false
        if (originalFile == null || !originalFile.isFile) return false
        if (outputFile == null || !outputFile.isFile || outputFile.length() <= 0L) return false
        if (originalFile.absolutePath == outputFile.absolutePath) return false
        return moveToTrash(originalFile) != null
    }

    @Synchronized
    fun listTrash(): List<TrashEntry> = try {
        if (!trashDir.isDirectory || !trashDir.canRead()) {
            emptyList()
        } else {
            val loaded = loadIndex()
            val entries = loaded.filter { File(it.trashedPath).isFile }
            if (entries.size != loaded.size && canWriteTrashDir()) {
                saveIndex(entries)
            }
            entries
        }
    } catch (_: Exception) {
        emptyList()
    }

    @Synchronized
    fun restore(entry: TrashEntry): Boolean = try {
        val trashedFile = File(entry.trashedPath)
        if (!trashedFile.isFile) {
            false
        } else {
            val original = File(entry.originalPath)
            original.parentFile?.mkdirs()
            val target = uniqueRestoreTarget(original)

            val restored = trashedFile.renameTo(target) || runCatching {
                trashedFile.copyTo(target, overwrite = false)
                trashedFile.delete()
            }.getOrDefault(false)

            if (restored && canWriteTrashDir()) {
                val remaining = loadIndex().filterNot { it.id == entry.id }
                saveIndex(remaining)
            }
            if (restored) notifyChanged()
            restored
        }
    } catch (_: Exception) {
        false
    }

    @Synchronized
    fun emptyTrash(): Int = try {
        if (!canWriteTrashDir()) {
            0
        } else {
            val entries = loadIndex()
            var deleted = 0
            for (entry in entries) {
                val f = File(entry.trashedPath)
                if (!f.exists() || f.delete()) {
                    deleted++
                }
            }
            trashDir.listFiles()?.forEach { f ->
                if (f.name != INDEX_FILE) {
                    f.delete()
                }
            }
            saveIndex(emptyList())
            notifyChanged()
            deleted
        }
    } catch (_: Exception) {
        0
    }

    private fun uniqueRestoreTarget(preferred: File): File {
        if (!preferred.exists()) return preferred
        val parent = preferred.parentFile ?: return preferred
        val stem = preferred.nameWithoutExtension
        val ext = preferred.extension
        var idx = 1
        while (true) {
            val candidateName = if (ext.isNotEmpty()) "$stem (restored $idx).$ext" else "$stem (restored $idx)"
            val candidate = File(parent, candidateName)
            if (!candidate.exists()) return candidate
            idx++
        }
    }

    private fun loadIndex(): List<TrashEntry> {
        if (!indexFile.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(indexFile.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        TrashEntry(
                            id = o.getString("id"),
                            originalPath = o.getString("original_path"),
                            originalName = o.getString("original_name"),
                            trashedPath = o.getString("trashed_path"),
                            sizeBytes = o.optLong("size_bytes", 0L),
                            trashedAtMs = o.optLong("trashed_at_ms", 0L),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun canWriteTrashDir(): Boolean = try {
        if (canWriteOverride != null) {
            canWriteOverride.invoke()
        } else {
            val requiresAllFiles = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                !trashDir.absolutePath.contains("/Android/data/") &&
                !Environment.isExternalStorageManager()
            if (requiresAllFiles) {
                false
            } else {
                (trashDir.isDirectory || trashDir.mkdirs()) && trashDir.canWrite()
            }
        }
    } catch (_: Exception) {
        false
    }

    private fun saveIndex(entries: List<TrashEntry>) {
        try {
            if (!canWriteTrashDir()) return
            val arr = JSONArray()
            for (e in entries) {
                arr.put(
                    JSONObject().apply {
                        put("id", e.id)
                        put("original_path", e.originalPath)
                        put("original_name", e.originalName)
                        put("trashed_path", e.trashedPath)
                        put("size_bytes", e.sizeBytes)
                        put("trashed_at_ms", e.trashedAtMs)
                    },
                )
            }
            indexFile.writeText(arr.toString())
        } catch (_: Exception) {
            // Best-effort index persistence; never crash on restricted storage.
        }
    }

    companion object {
        private const val INDEX_FILE = ".zc_trash_index.json"
        private val _revision = MutableStateFlow(0L)
        val revision: StateFlow<Long> = _revision.asStateFlow()

        internal fun notifyChanged() {
            _revision.value = _revision.value + 1L
        }

        fun defaultTrashDir(context: Context): File = try {
            @Suppress("DEPRECATION")
            val docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
            val candidate = File(File(docs, "ZeroConverter"), ".Trash")
            val hasExternalWrite = Build.VERSION.SDK_INT < Build.VERSION_CODES.R ||
                Environment.isExternalStorageManager()
            if (hasExternalWrite && (candidate.isDirectory || candidate.mkdirs()) && candidate.canWrite()) {
                candidate
            } else {
                val fallbackBase = context.getExternalFilesDir(null) ?: context.filesDir
                File(File(fallbackBase, "ZeroConverter"), ".Trash").apply { mkdirs() }
            }
        } catch (_: Exception) {
            val fallbackBase = context.getExternalFilesDir(null) ?: context.filesDir
            File(File(fallbackBase, "ZeroConverter"), ".Trash").apply { runCatching { mkdirs() } }
        }

        fun forContext(context: Context): SafeTrashManager =
            SafeTrashManager(defaultTrashDir(context))
    }
}
