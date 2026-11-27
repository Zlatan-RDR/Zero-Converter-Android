package com.zerofoundry.zeroconverter.service

import java.io.File

data class RenameModifiers(
    val cleanName: String,
    val askOptions: Boolean = false,
    val keepOriginal: Boolean = false,
    val maxSize: Int? = null,
) {
    fun any(): Boolean = askOptions || keepOriginal || maxSize != null
}

data class FolderRenameDecision(
    val cleanFolderName: String,
    val targetFormat: String,
    val modifiers: RenameModifiers,
)

data class FileRenameDecision(
    val cleanFileName: String,
    val stem: String,
    val targetFormat: String,
    val modifiers: RenameModifiers,
)

data class FolderScanResult(
    val eligibleFiles: List<File>,
    val skippedLargeCount: Int,
    val truncated: Boolean,
)

/**
 * Pure Kotlin mirror of ZeroConverter's `rename_convert/rule.rs`:
 * - Modifiers in any order: `&` (toggle keep original), `@N` (resize longest side), `+` (ask options)
 * - Folder rename: `Album.jpg`, `Textures.dds&@512`
 * - Folder cap: 2,000 files, skipping files > 100 MB automatically
 */
object RenameRuleEngine {
    const val SIZE_MIN = 16
    const val SIZE_MAX = 16_384
    const val MAX_FOLDER_FILES = 2_000
    const val LARGE_FILE_BYTES = 100L * 1024L * 1024L

    val ALL_READABLE_EXTENSIONS = setOf(
        // Images & textures & HDR
        "png", "jpg", "jpeg", "webp", "bmp", "tiff", "tif", "ico", "qoi", "tga",
        "svg", "gif", "psd", "jxl", "dds", "ktx2", "exr", "hdr",
        // Audio
        "wav", "mp3", "flac", "aiff", "aif", "opus", "ogg", "aac", "m4a",
        // Video
        "mp4", "m4v", "mkv", "mov", "webm", "avi",
    )

    val ALL_WRITABLE_EXTENSIONS = setOf(
        // Images & textures & HDR & PDF
        "png", "jpg", "webp", "bmp", "tiff", "ico", "qoi", "tga", "pdf", "avif",
        "dds", "ktx2", "exr", "hdr",
        // Audio
        "wav", "mp3", "flac", "aiff", "opus", "m4a", "aac",
        // Video & GIF
        "mp4", "mkv", "mov", "webm", "gif",
    )

    fun canonicalExt(ext: String): String = when (ext.lowercase()) {
        "jpeg" -> "jpg"
        "tif" -> "tiff"
        "aif" -> "aiff"
        "m4v" -> "mp4"
        else -> ext.lowercase()
    }

    /**
     * Parses `&`, `@N`, `+` suffixes in ANY order (each at most once), matching `rule.rs::split_modifiers`.
     * Example: `photo.webp&@1080+` -> cleanName=`photo.webp`, keepOriginal=true, maxSize=1080, askOptions=true.
     */
    fun parseModifiers(name: String): RenameModifiers {
        var askOptions = false
        var keepOriginal = false
        var maxSize: Int? = null
        var rest = name

        while (true) {
            if (!askOptions && rest.endsWith('+')) {
                askOptions = true
                rest = rest.dropLast(1)
            } else if (!keepOriginal && rest.endsWith('&')) {
                keepOriginal = true
                rest = rest.dropLast(1)
            } else if (maxSize == null && '@' in rest) {
                val idx = rest.lastIndexOf('@')
                val head = rest.substring(0, idx)
                val digits = rest.substring(idx + 1)
                val parsed = if (digits.isNotEmpty() && digits.length <= 5 && digits.all(Char::isDigit)) {
                    digits.toIntOrNull()
                } else {
                    null
                }
                if (parsed != null && parsed in SIZE_MIN..SIZE_MAX) {
                    maxSize = parsed
                    rest = head
                } else {
                    break
                }
            } else {
                break
            }
        }

        return RenameModifiers(
            cleanName = rest,
            askOptions = askOptions,
            keepOriginal = keepOriginal,
            maxSize = maxSize,
        )
    }

    fun decideFolderRename(
        folderName: String,
        writableFormats: Set<String> = ALL_WRITABLE_EXTENSIONS,
    ): FolderRenameDecision? {
        if (folderName.startsWith(".")) return null
        val mods = parseModifiers(folderName)
        val dot = mods.cleanName.lastIndexOf('.')
        if (dot <= 0 || dot == mods.cleanName.length - 1) return null
        val cleanFolder = mods.cleanName.substring(0, dot)
        val rawExt = mods.cleanName.substring(dot + 1)
        val target = canonicalExt(rawExt)
        if (target !in writableFormats) return null
        return FolderRenameDecision(
            cleanFolderName = cleanFolder,
            targetFormat = target,
            modifiers = mods,
        )
    }

    fun decideFileRename(
        fileName: String,
        writableFormats: Set<String> = ALL_WRITABLE_EXTENSIONS,
    ): FileRenameDecision? {
        if (fileName.startsWith(".") || fileName.startsWith("zero_tmp_")) return null
        val mods = parseModifiers(fileName)
        val dot = mods.cleanName.lastIndexOf('.')
        if (dot <= 0 || dot == mods.cleanName.length - 1) return null
        val stem = mods.cleanName.substring(0, dot)
        val rawExt = mods.cleanName.substring(dot + 1)
        val target = canonicalExt(rawExt)
        if (target !in writableFormats) return null
        return FileRenameDecision(
            cleanFileName = mods.cleanName,
            stem = stem,
            targetFormat = target,
            modifiers = mods,
        )
    }

    fun shouldKeepOriginal(globalKeepOriginal: Boolean, markToggleKeep: Boolean): Boolean =
        globalKeepOriginal xor markToggleKeep

    /**
     * Collects eligible files inside a renamed folder (e.g. `Album.jpg`):
     * - Caps at [MAX_FOLDER_FILES] (2,000)
     * - Skips files > 100 MB ([LARGE_FILE_BYTES]) automatically
     * - Ignores hidden/temp files and files already matching [targetFormat]
     */
    fun collectFolderConversionCandidates(
        folder: File,
        targetFormat: String,
        maxFiles: Int = MAX_FOLDER_FILES,
        maxFileBytes: Long = LARGE_FILE_BYTES,
        readableFormats: Set<String> = ALL_READABLE_EXTENSIONS,
    ): FolderScanResult {
        if (!folder.isDirectory) return FolderScanResult(emptyList(), 0, false)
        val eligible = mutableListOf<File>()
        var skippedLarge = 0
        var truncated = false

        fun walk(dir: File) {
            if (eligible.size >= maxFiles) {
                truncated = true
                return
            }
            val children = dir.listFiles()?.sortedBy { it.name } ?: return
            for (child in children) {
                if (eligible.size >= maxFiles) {
                    truncated = true
                    return
                }
                if (child.name.startsWith(".") || child.name.startsWith("zero_tmp_") || child.name.startsWith(".tmp_")) {
                    continue
                }
                if (child.isDirectory) {
                    walk(child)
                } else if (child.isFile) {
                    val ext = canonicalExt(child.extension)
                    if (ext !in readableFormats || ext == targetFormat) continue
                    if (child.length() > maxFileBytes) {
                        skippedLarge++
                        continue
                    }
                    eligible.add(child)
                }
            }
        }

        walk(folder)
        return FolderScanResult(
            eligibleFiles = eligible,
            skippedLargeCount = skippedLarge,
            truncated = truncated,
        )
    }
}
