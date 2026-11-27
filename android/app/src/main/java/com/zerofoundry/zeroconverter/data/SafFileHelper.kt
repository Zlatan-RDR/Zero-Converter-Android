package com.zerofoundry.zeroconverter.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.util.UUID

data class StagedInput(
    val sourceUri: Uri?,
    val localPath: String,
    val displayName: String,
)

data class FolderImportResult(
    val inputs: List<StagedInput>,
    val truncated: Boolean,
)

object SafFileHelper {
    const val MAX_FOLDER_FILES = 2000

    fun stagingDir(context: Context): File =
        File(context.filesDir, "staging").apply { mkdirs() }

    fun defaultOutputDir(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, "ZeroConverterOutput")
            .apply { mkdirs() }

    fun cacheThumbDir(context: Context): File =
        File(context.cacheDir, "zc_thumbs").apply { mkdirs() }

    fun stageUri(context: Context, uri: Uri): StagedInput? {
        val displayName = resolveDisplayName(context, uri) ?: "input_${UUID.randomUUID()}"
        val safeName = sanitizeFileName(displayName)
        val batchFolder = File(stagingDir(context), UUID.randomUUID().toString()).apply { mkdirs() }
        val dest = File(batchFolder, safeName)
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { out -> input.copyTo(out) }
            } ?: return null
            StagedInput(sourceUri = uri, localPath = dest.absolutePath, displayName = safeName)
        } catch (_: Exception) {
            dest.delete()
            null
        }
    }

    fun stageFolderTree(context: Context, treeUri: Uri): FolderImportResult {
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: return FolderImportResult(emptyList(), false)
        val collected = mutableListOf<StagedInput>()
        var truncated = false

        fun walk(doc: DocumentFile) {
            if (collected.size >= MAX_FOLDER_FILES) {
                truncated = true
                return
            }
            for (child in doc.listFiles()) {
                if (collected.size >= MAX_FOLDER_FILES) {
                    truncated = true
                    return
                }
                val name = child.name ?: continue
                if (name.startsWith(".")) continue
                if (child.isDirectory) {
                    walk(child)
                } else if (child.isFile) {
                    stageUri(context, child.uri)?.let { collected.add(it) }
                }
            }
        }

        walk(root)
        return FolderImportResult(collected, truncated)
    }

    /**
     * Exports a converted output file either to the user's chosen SAF folder or to
     * `Documents/ZeroConverter`. Removes the temporary staging output after successful export.
     */
    fun publishOutput(
        context: Context,
        outputFile: File,
        outputTreeUriString: String?,
    ): Uri? {
        if (!outputFile.isFile) return null
        val mime = guessMimeType(outputFile.extension)

        if (!outputTreeUriString.isNullOrBlank()) {
            val treeUri = Uri.parse(outputTreeUriString)
            val tree = DocumentFile.fromTreeUri(context, treeUri)
            if (tree != null && tree.canWrite()) {
                val created = tree.createFile(mime, outputFile.name)
                if (created != null) {
                    val copied = runCatching {
                        context.contentResolver.openOutputStream(created.uri)?.use { out ->
                            outputFile.inputStream().use { inp -> inp.copyTo(out) }
                        } != null
                    }.getOrDefault(false)
                    if (copied) {
                        outputFile.delete()
                        return created.uri
                    }
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, outputFile.name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    "${Environment.DIRECTORY_DOCUMENTS}/ZeroConverter",
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = runCatching { context.contentResolver.insert(collection, values) }.getOrNull()
            if (uri != null) {
                val copied = runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        outputFile.inputStream().use { inp -> inp.copyTo(out) }
                    } != null
                }.getOrDefault(false)
                if (copied) {
                    val doneValues = ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }
                    runCatching { context.contentResolver.update(uri, doneValues, null, null) }
                    outputFile.delete()
                    return uri
                } else {
                    runCatching { context.contentResolver.delete(uri, null, null) }
                }
            }
        } else {
            @Suppress("DEPRECATION")
            val docsDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
                "ZeroConverter",
            )
            if ((docsDir.exists() || docsDir.mkdirs()) && docsDir.canWrite()) {
                val dest = uniqueFileInDir(docsDir, outputFile.name)
                val copied = runCatching {
                    outputFile.copyTo(dest, overwrite = false)
                    true
                }.getOrDefault(false)
                if (copied) {
                    outputFile.delete()
                    return FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        dest,
                    )
                }
            }
        }

        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            outputFile,
        )
    }

    private fun uniqueFileInDir(dir: File, fileName: String): File {
        val base = fileName.substringBeforeLast('.', fileName)
        val ext = fileName.substringAfterLast('.', "")
        var candidate = File(dir, fileName)
        var idx = 1
        while (candidate.exists()) {
            val suffix = if (ext.isNotEmpty()) "$base ($idx).$ext" else "$base ($idx)"
            candidate = File(dir, suffix)
            idx++
        }
        return candidate
    }

    fun openFileIntent(context: Context, fileOrUri: String, formatExt: String = ""): Intent {
        val uri = resolvePlayableUri(context, fileOrUri)
        val ext = formatExt.ifBlank { fileOrUri.substringAfterLast('.', "") }.lowercase()
        val mime = guessMimeType(ext)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun shareFileIntent(context: Context, fileOrUri: String, formatExt: String = ""): Intent {
        val uri = resolvePlayableUri(context, fileOrUri)
        val ext = formatExt.ifBlank { fileOrUri.substringAfterLast('.', "") }.lowercase()
        val mime = guessMimeType(ext)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(sendIntent, null).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun shareMultipleFilesIntent(context: Context, outputs: List<Pair<String, String>>): Intent {
        if (outputs.size == 1) {
            return shareFileIntent(context, outputs.first().first, outputs.first().second)
        }
        val uris = ArrayList<Uri>(outputs.size)
        for ((pathOrUri, _) in outputs) {
            uris.add(resolvePlayableUri(context, pathOrUri))
        }
        val sendIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(sendIntent, null).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun resolvePlayableUri(context: Context, fileOrUri: String): Uri =
        if (fileOrUri.startsWith("content://")) {
            Uri.parse(fileOrUri)
        } else {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(fileOrUri))
        }

    fun resolveDisplayName(context: Context, uri: Uri): String? {
        if (uri.scheme == "file") {
            return uri.lastPathSegment
        }
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return cursor.getString(idx)
                }
            }
        return uri.lastPathSegment
    }

    fun resolveRealPathFromTreeUri(treeUri: Uri): String? {
        val docId = treeUri.lastPathSegment ?: return null
        val parts = docId.split(":", limit = 2)
        if (parts.size == 2 && parts[0] == "primary") {
            return "${Environment.getExternalStorageDirectory().absolutePath}/${parts[1]}"
        }
        return null
    }

    private fun sanitizeFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
        return base.replace(Regex("[\\x00-\\x1F]"), "_").ifBlank { "file" }
    }

    fun guessMimeType(ext: String): String {
        val lower = ext.lowercase()
        val fromMap = runCatching {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(lower)
        }.getOrNull()
        return fromMap ?: when (lower) {
            "webp" -> "image/webp"
            "avif" -> "image/avif"
            "jxl" -> "image/jxl"
            "svg" -> "image/svg+xml"
            "pdf" -> "application/pdf"
            "opus" -> "audio/opus"
            "flac" -> "audio/flac"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            else -> "application/octet-stream"
        }
    }
}
