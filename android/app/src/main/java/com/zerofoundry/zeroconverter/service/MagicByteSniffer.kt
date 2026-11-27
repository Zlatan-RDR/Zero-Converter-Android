package com.zerofoundry.zeroconverter.service

import java.io.File

/**
 * Pure Kotlin magic-byte sniffer mirroring ZeroConverter's `core/sniff.rs`.
 * Identifies a file's true format from its header bytes regardless of its current extension.
 */
object MagicByteSniffer {
    private const val HEADER_READ_BYTES = 512

    fun sniffFile(file: File): String? {
        if (!file.isFile) return null
        val buf = ByteArray(HEADER_READ_BYTES)
        val read = runCatching {
            file.inputStream().use { inp ->
                var total = 0
                while (total < buf.size) {
                    val n = inp.read(buf, total, buf.size - total)
                    if (n <= 0) break
                    total += n
                }
                total
            }
        }.getOrDefault(0)
        if (read <= 0) return null
        return sniffBytes(buf.copyOf(read))
    }

    fun sniffBytes(h: ByteArray): String? {
        fun at(off: Int, magic: ByteArray): Boolean {
            if (h.size < off + magic.size) return false
            for (i in magic.indices) {
                if (h[off + i] != magic[i]) return false
            }
            return true
        }

        fun atAscii(off: Int, text: String): Boolean = at(off, text.toByteArray(Charsets.US_ASCII))

        fun containsAscii(limit: Int, needle: String): Boolean {
            val len = minOf(h.size, limit)
            val slice = String(h, 0, len, Charsets.ISO_8859_1)
            return slice.contains(needle)
        }

        if (at(0, byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))) return "png"
        if (at(0, byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()))) return "jpg"
        if (atAscii(0, "GIF87a") || atAscii(0, "GIF89a")) return "gif"
        if (atAscii(0, "RIFF") && atAscii(8, "WEBP")) return "webp"
        if (atAscii(0, "RIFF") && atAscii(8, "WAVE")) return "wav"
        if (atAscii(0, "RIFF") && atAscii(8, "AVI ")) return "avi"
        if (atAscii(0, "BM") && h.size >= 14) return "bmp"
        if (at(0, byteArrayOf(0x49, 0x49, 0x2A, 0x00)) || at(0, byteArrayOf(0x4D, 0x4D, 0x00, 0x2A))) return "tiff"
        if (at(0, byteArrayOf(0x00, 0x00, 0x01, 0x00)) && h.size >= 6 && !(h[4] == 0.toByte() && h[5] == 0.toByte())) return "ico"
        if (atAscii(0, "qoif")) return "qoi"
        if (atAscii(0, "8BPS")) return "psd"
        if (at(0, byteArrayOf(0xFF.toByte(), 0x0A)) || at(0, byteArrayOf(0x00, 0x00, 0x00, 0x0C, 0x4A, 0x58, 0x4C, 0x20, 0x0D, 0x0A, 0x87.toByte(), 0x0A))) return "jxl"
        if (at(0, byteArrayOf(0x76, 0x2F, 0x31, 0x01))) return "exr"
        if (atAscii(0, "#?RADIANCE") || atAscii(0, "#?RGBE")) return "hdr"
        if (atAscii(0, "DDS ")) return "dds"
        if (at(0, byteArrayOf(0xAB.toByte(), 0x4B, 0x54, 0x58, 0x20, 0x32, 0x30, 0xBB.toByte(), 0x0D, 0x0A, 0x1A, 0x0A))) return "ktx2"
        if (atAscii(0, "%PDF-")) return "pdf"
        if (atAscii(0, "fLaC")) return "flac"
        if (atAscii(0, "OggS")) {
            return if (containsAscii(minOf(h.size, 128), "OpusHead")) "opus" else "ogg"
        }
        if (atAscii(0, "FORM") && (atAscii(8, "AIFF") || atAscii(8, "AIFC"))) return "aiff"
        if (atAscii(4, "ftyp") && h.size >= 12) {
            val brand = String(h, 8, 4, Charsets.ISO_8859_1)
            return when (brand) {
                "avif", "avis" -> "avif"
                "M4A ", "M4B " -> "m4a"
                "qt  " -> "mov"
                else -> "mp4"
            }
        }
        if (at(0, byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()))) {
            return if (containsAscii(minOf(h.size, 64), "webm")) "webm" else "mkv"
        }
        if (atAscii(0, "ID3")) return "mp3"
        if (h.size >= 2 && (h[0].toInt() and 0xFF) == 0xFF) {
            val b1 = h[1].toInt() and 0xFF
            if ((b1 and 0xF6) == 0xF0) return "aac"
            if ((b1 and 0xE0) == 0xE0 && (b1 and 0x06) != 0) return "mp3"
        }
        val text = String(h, 0, minOf(h.size, 256), Charsets.UTF_8)
            .trimStart('\uFEFF')
            .trimStart()
        if (text.startsWith("<svg") || (text.startsWith("<?xml") && text.contains("<svg"))) return "svg"
        if (containsAscii(h.size, "<svg")) return "svg"
        return null
    }

    fun familyOf(format: String): String = when (format.lowercase()) {
        "png", "jpg", "jpeg", "webp", "bmp", "tiff", "tif", "ico", "qoi", "tga",
        "svg", "gif", "psd", "jxl", "pdf", "avif", "dds", "ktx2", "exr", "hdr" -> "image"
        "wav", "mp3", "flac", "aiff", "aif", "opus", "ogg", "aac", "m4a" -> "audio"
        "mp4", "m4v", "mkv", "mov", "webm", "avi" -> "video"
        else -> "unknown"
    }
}
