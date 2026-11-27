package com.zerofoundry.zeroconverter.ui

import android.content.Context
import androidx.annotation.StringRes
import com.zerofoundry.zeroconverter.R
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

data class LocalizedStringSpec(
    @StringRes val resId: Int,
    val formatArg: String? = null,
)

/**
 * Pure formatting and localization helpers for ZeroConverter UI.
 * Safe in both Android runtime and JVM unit tests (pure formatting without lifecycle or UI tree coupling).
 */
object UiFormatters {

    private val VOLUME_PREFIX_REGEX = Regex("^[A-Za-z0-9_\\-]+:")
    private val MP3_REGEX = Regex("^Successfully encoded to MP3 \\((.+)\\)$")
    private val WAV_REGEX = Regex("^Successfully converted to WAV \\((.+)\\)$")
    private val FLAC_REGEX = Regex("^Successfully encoded to FLAC \\((.+)\\)$")
    private val AIFF_REGEX = Regex("^Successfully converted to AIFF \\((.+)\\)$")

    fun formatDurationMmSs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }

    /**
     * Strips raw Android SAF prefixes (`primary:`, `home:`, `raw:`) so users see clean
     * folder names (e.g. `خاص بتطبيق التحويل` instead of `primary:خاص بتطبيق التحويل`).
     */
    fun cleanSafFolderDisplay(rawUriOrPath: String, internalStorageLabel: String = "Internal Storage"): String {
        val decoded = runCatching {
            URLDecoder.decode(rawUriOrPath.replace("+", "%2B"), StandardCharsets.UTF_8.name())
        }.getOrDefault(rawUriOrPath)

        val segment = when {
            decoded.contains("/document/") -> decoded.substringAfterLast("/document/")
            decoded.contains("/tree/") -> decoded.substringAfterLast("/tree/")
            else -> decoded
        }.trim()

        val withoutRaw = segment
            .removePrefix("raw:")
            .removePrefix("/storage/emulated/0/")
            .trimStart('/')

        val stripped = when {
            withoutRaw.equals("primary:", ignoreCase = true) ||
                withoutRaw.equals("home:", ignoreCase = true) -> internalStorageLabel
            withoutRaw.startsWith("primary:", ignoreCase = true) ||
                withoutRaw.startsWith("home:", ignoreCase = true) ->
                withoutRaw.substringAfter(':').trimStart('/')
            VOLUME_PREFIX_REGEX.containsMatchIn(withoutRaw) && !withoutRaw.contains("://") -> {
                withoutRaw.substringAfter(':').trimStart('/').ifBlank { internalStorageLabel }
            }
            else -> withoutRaw
        }
        return stripped.ifBlank { internalStorageLabel }
    }

    @StringRes
    fun resolveJobStatusRes(status: String): Int? = when (status) {
        "Completed" -> R.string.zc_status_completed
        "Queued" -> R.string.zc_status_queued
        "Running" -> R.string.zc_status_running
        "Failed" -> R.string.zc_status_failed
        "Cancelled" -> R.string.zc_status_cancelled
        "Pending" -> R.string.zc_queue_waiting
        else -> null
    }

    fun resolveJobMessageSpec(rawMessage: String): LocalizedStringSpec? {
        val trimmed = rawMessage.trim()
        if (trimmed.isEmpty()) return LocalizedStringSpec(R.string.zc_status_done)

        return when {
            trimmed == "Image conversion completed successfully" ->
                LocalizedStringSpec(R.string.msg_image_completed)
            trimmed == "Image to PDF conversion completed successfully" ->
                LocalizedStringSpec(R.string.msg_image_pdf_completed)
            trimmed == "Checking input and options..." ->
                LocalizedStringSpec(R.string.msg_checking_input)
            trimmed == "Preparing execution steps..." ->
                LocalizedStringSpec(R.string.msg_preparing_steps)
            trimmed == "Performing conversion..." ->
                LocalizedStringSpec(R.string.msg_performing_conversion)
            trimmed == "Fast stream copy" || trimmed == "Fast stream copy (-c copy)" ->
                LocalizedStringSpec(R.string.msg_fast_stream_copy)
            trimmed == "Two-pass palette GIF" ->
                LocalizedStringSpec(R.string.msg_two_pass_gif)
            trimmed == "Hardware-accelerated conversion via Media3" ->
                LocalizedStringSpec(R.string.msg_media3_completed)
            trimmed == "Hardware encoding (Media3)…" ->
                LocalizedStringSpec(R.string.msg_media3_encoding)
            trimmed == "Probing media streams…" ->
                LocalizedStringSpec(R.string.msg_probing_media)
            trimmed.startsWith("FFmpeg transcode to ") ->
                LocalizedStringSpec(
                    R.string.msg_ffmpeg_transcode_to,
                    trimmed.removePrefix("FFmpeg transcode to "),
                )
            trimmed.startsWith("Audio extraction (") && trimmed.endsWith(")") ->
                LocalizedStringSpec(
                    R.string.msg_audio_extraction,
                    trimmed.removePrefix("Audio extraction (").removeSuffix(")"),
                )
            trimmed == "Successfully converted to Ogg/Opus" ->
                LocalizedStringSpec(R.string.msg_audio_converted_opus)
            MP3_REGEX.matchEntire(trimmed) != null ->
                LocalizedStringSpec(R.string.msg_audio_encoded_mp3, MP3_REGEX.matchEntire(trimmed)!!.groupValues[1])
            WAV_REGEX.matchEntire(trimmed) != null ->
                LocalizedStringSpec(R.string.msg_audio_converted_wav, WAV_REGEX.matchEntire(trimmed)!!.groupValues[1])
            FLAC_REGEX.matchEntire(trimmed) != null ->
                LocalizedStringSpec(R.string.msg_audio_encoded_flac, FLAC_REGEX.matchEntire(trimmed)!!.groupValues[1])
            AIFF_REGEX.matchEntire(trimmed) != null ->
                LocalizedStringSpec(R.string.msg_audio_converted_aiff, AIFF_REGEX.matchEntire(trimmed)!!.groupValues[1])
            trimmed == "Done" -> LocalizedStringSpec(R.string.zc_status_done)
            trimmed == "Queued" -> LocalizedStringSpec(R.string.zc_status_queued)
            trimmed == "Converting..." -> LocalizedStringSpec(R.string.zc_queue_converting)
            trimmed == "Cancelled" -> LocalizedStringSpec(R.string.zc_status_cancelled)
            trimmed == "Failed to finalize output" -> LocalizedStringSpec(R.string.msg_failed_finalize)
            trimmed == "FFmpeg conversion failed" -> LocalizedStringSpec(R.string.msg_ffmpeg_failed)
            trimmed == "FFmpeg produced no output file" -> LocalizedStringSpec(R.string.msg_ffmpeg_no_output)
            trimmed == "Delegated to FFmpeg engine" -> LocalizedStringSpec(R.string.msg_delegated_ffmpeg)
            else -> null
        }
    }

    fun localizeJobStatus(context: Context, status: String): String =
        resolveJobStatusRes(status)?.let { context.getString(it) } ?: status

    fun localizeJobMessage(context: Context, rawMessage: String): String {
        val spec = resolveJobMessageSpec(rawMessage) ?: return rawMessage
        return if (spec.formatArg != null) {
            context.getString(spec.resId, spec.formatArg)
        } else {
            context.getString(spec.resId)
        }
    }
}
