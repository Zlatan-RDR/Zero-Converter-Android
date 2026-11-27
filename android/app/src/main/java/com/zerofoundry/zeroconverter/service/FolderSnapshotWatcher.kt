package com.zerofoundry.zeroconverter.service

import java.io.File
import java.util.concurrent.ConcurrentHashMap

sealed class SnapshotDetection {
    data class FolderRenamed(
        val parentDir: File,
        val folder: File,
        val decision: FolderRenameDecision,
    ) : SnapshotDetection()

    data class FileRenamed(
        val parentDir: File,
        val file: File,
        val detectedFormat: String,
        val decision: FileRenameDecision,
    ) : SnapshotDetection()
}

/**
 * Lightweight Snapshot Polling Diff watcher resilient to Android 11-16 FUSE / MediaStore
 * limitations where `FileObserver` often drops `MOVED_TO` rename events from file managers.
 *
 * Scans watched roots and their direct subdirectories, tracks entry sets per directory, and
 * emits detections only when a new folder/file name matches ZeroConverter rename rules.
 */
class FolderSnapshotWatcher(
    private val ignoredDirPredicate: (File) -> Boolean = { defaultIgnored(it) },
    private val cooldownMs: Long = 3_000L,
) {
    private val snapshot = ConcurrentHashMap<String, Set<String>>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val cooldownUntil = ConcurrentHashMap<String, Long>()

    fun seed(roots: List<File>) {
        snapshot.clear()
        for (root in roots) {
            for (dir in expandOneLevel(root)) {
                snapshot[dir.absolutePath] = listChildNames(dir)
            }
        }
    }

    fun markCooldown(path: String, nowMs: Long = System.currentTimeMillis()) {
        cooldownUntil[path] = nowMs + cooldownMs
    }

    fun markInFlight(path: String) {
        inFlight.add(path)
    }

    fun clearInFlight(path: String, nowMs: Long = System.currentTimeMillis()) {
        inFlight.remove(path)
        cooldownUntil[path] = nowMs + cooldownMs
    }

    fun pollOnce(roots: List<File>, nowMs: Long = System.currentTimeMillis()): List<SnapshotDetection> {
        val detections = mutableListOf<SnapshotDetection>()
        val activeDirs = mutableSetOf<String>()

        for (root in roots) {
            for (dir in expandOneLevel(root)) {
                val dirKey = dir.absolutePath
                activeDirs.add(dirKey)

                val currentNames = listChildNames(dir)
                val previousNames = snapshot.put(dirKey, currentNames) ?: continue
                val added = currentNames - previousNames

                for (name in added) {
                    if (name.startsWith(".") || name.startsWith("zero_tmp_") || name.startsWith(".tmp_")) {
                        continue
                    }
                    val entry = File(dir, name)
                    if (!entry.exists()) continue
                    val entryPath = entry.absolutePath
                    if (entryPath in inFlight) continue
                    val until = cooldownUntil[entryPath]
                    if (until != null && nowMs < until) continue

                    if (entry.isDirectory) {
                        val folderDecision = RenameRuleEngine.decideFolderRename(name) ?: continue
                        inFlight.add(entryPath)
                        detections.add(SnapshotDetection.FolderRenamed(dir, entry, folderDecision))
                    } else if (entry.isFile) {
                        val fileDecision = RenameRuleEngine.decideFileRename(name) ?: continue
                        val sniffed = MagicByteSniffer.sniffFile(entry) ?: continue
                        val trueExt = RenameRuleEngine.canonicalExt(sniffed)
                        val isSameWithoutMarks = trueExt == fileDecision.targetFormat &&
                            !fileDecision.modifiers.any() &&
                            !(trueExt == "mp4" && fileDecision.targetFormat == "m4a")
                        if (isSameWithoutMarks) continue

                        inFlight.add(entryPath)
                        detections.add(
                            SnapshotDetection.FileRenamed(
                                parentDir = dir,
                                file = entry,
                                detectedFormat = trueExt,
                                decision = fileDecision,
                            ),
                        )
                    }
                }
            }
        }

        // Prune directories that no longer exist
        snapshot.keys.retainAll(activeDirs)
        return detections
    }

    private fun expandOneLevel(root: File): List<File> {
        if (!root.isDirectory || ignoredDirPredicate(root)) return emptyList()
        val out = mutableListOf(root)
        val children = root.listFiles() ?: return out
        for (child in children) {
            if (child.isDirectory && !ignoredDirPredicate(child)) {
                out.add(child)
            }
        }
        return out
    }

    private fun listChildNames(dir: File): Set<String> {
        val list = dir.list() ?: return emptySet()
        return list.toSet()
    }

    companion object {
        fun defaultIgnored(dir: File): Boolean {
            val name = dir.name
            return name.startsWith(".") || name.startsWith("zero_tmp_") || name == "Android"
        }
    }
}
