package com.zerofoundry.zeroconverter.video

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.util.Locale
import kotlin.coroutines.coroutineContext

data class VideoConversionOptions(
    val quality: Int = 90,
    val preferFastTransmux: Boolean = true,
    val preferMedia3: Boolean = true,
    val bitrateKbps: Int? = null,
    val trimStartMs: Long? = null,
    val trimEndMs: Long? = null,
    val targetSizeMb: Double? = null,
)

fun readVideoDurationMs(filePath: String): Long {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(filePath)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull()
            ?.coerceAtLeast(0L)
            ?: 0L
    } catch (_: Exception) {
        0L
    } finally {
        runCatching { retriever.release() }
    }
}

data class VideoConversionResult(
    val success: Boolean,
    val outputPath: String?,
    val message: String,
    val usedTransmux: Boolean = false,
)

data class ProbeMediaSummary(
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val durationMs: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
)

data class FfmpegPlan(
    val commands: List<List<String>>,
    val isPureCopy: Boolean,
    val description: String,
)

interface VideoTranscoder {
    val name: String
    suspend fun convert(
        context: Context,
        inputFile: File,
        outputFile: File,
        targetFormat: String,
        options: VideoConversionOptions,
        onProgress: (Float, String) -> Unit,
    ): VideoConversionResult
}

/**
 * Pure FFmpeg planning table mirroring ZeroConverter's `handlers/video/plan.rs`:
 * - Stream copy (`-c copy`) whenever target container holds the source codecs
 * - Re-encode only incompatible streams (MP4/MOV/MKV -> H.264/MPEG4 + AAC; WebM -> VP9 + Opus)
 * - Two-pass palette GIF (`palettegen` + `paletteuse`)
 * - Audio extraction to WAV, MP3, FLAC, AIFF, Opus, M4A, AAC
 */
object FfmpegCommandPlanner {
    val READABLE_VIDEO_FORMATS = setOf("mp4", "m4v", "mkv", "mov", "webm", "avi")
    val WRITABLE_CONTAINER_FORMATS = setOf("mp4", "mkv", "mov", "webm")
    val WRITABLE_AUDIO_TARGETS = setOf("wav", "mp3", "flac", "aiff", "opus", "m4a", "aac")

    fun videoFitsContainer(container: String, codec: String?): Boolean {
        val c = codec?.lowercase() ?: return false
        return when (container.lowercase()) {
            "mp4" -> c in setOf("h264", "hevc", "av1", "mpeg4", "mpeg2video", "vp9")
            "mov" -> c in setOf("h264", "hevc", "mpeg4", "mpeg2video", "prores", "mjpeg", "dnxhd", "rawvideo")
            "mkv" -> true
            "webm" -> c in setOf("vp8", "vp9", "av1")
            else -> false
        }
    }

    fun audioFitsContainer(container: String, codec: String?): Boolean {
        val c = codec?.lowercase() ?: return false
        return when (container.lowercase()) {
            "mp4" -> c in setOf("aac", "mp3", "ac3", "eac3", "alac", "opus")
            "mov" -> c in setOf("aac", "mp3", "ac3", "eac3", "alac") || c.startsWith("pcm_")
            "mkv" -> true
            "webm" -> c in setOf("opus", "vorbis")
            else -> false
        }
    }

    fun computeTargetVideoBitrateKbps(
        targetSizeMb: Double,
        durationSec: Double,
        audioBitrateKbps: Int = 128,
    ): Int {
        val safeSec = durationSec.coerceAtLeast(0.5)
        val raw = ((targetSizeMb * 8192.0 * 0.92) / safeSec).toInt() - audioBitrateKbps
        return maxOf(150, raw)
    }

    fun recommendedDownscaleHeight(videoBitrateKbps: Int, sourceHeight: Int): Int? = when {
        videoBitrateKbps < 500 && (sourceHeight <= 0 || sourceHeight > 480) -> 480
        videoBitrateKbps < 1200 && (sourceHeight <= 0 || sourceHeight > 720) -> 720
        else -> null
    }

    private fun buildTrimArgs(options: VideoConversionOptions): List<String> {
        val args = mutableListOf<String>()
        val startMs = options.trimStartMs?.takeIf { it > 0L }
        val endMs = options.trimEndMs?.takeIf { end -> end > (startMs ?: 0L) }
        if (startMs != null) {
            args.addAll(listOf("-ss", String.format(Locale.US, "%.3f", startMs / 1000.0)))
        }
        if (endMs != null) {
            args.addAll(listOf("-to", String.format(Locale.US, "%.3f", endMs / 1000.0)))
        }
        return args
    }

    fun plan(
        inputPath: String,
        outputPath: String,
        targetFormat: String,
        media: ProbeMediaSummary,
        options: VideoConversionOptions,
        palettePath: String? = null,
        availableEncoders: Set<String> = emptySet(),
    ): FfmpegPlan {
        val target = targetFormat.lowercase()
        val br = options.bitrateKbps ?: 192
        val q = options.quality.coerceIn(1, 100)
        val trimArgs = buildTrimArgs(options)
        val hasTrim = trimArgs.isNotEmpty()
        val targetSizeMb = options.targetSizeMb?.takeIf { it > 0.0 }

        val effectiveDurationSec = run {
            val start = options.trimStartMs?.coerceAtLeast(0L) ?: 0L
            val end = options.trimEndMs?.takeIf { it > start } ?: media.durationMs
            val spanMs = (end - start).takeIf { it > 0L } ?: media.durationMs
            spanMs.coerceAtLeast(500L) / 1000.0
        }

        if (target == "gif") {
            val pal = palettePath ?: "$outputPath.palette.png"
            val vfScale = "fps=12,scale=min(480\\,iw):-1:flags=lanczos"
            val pass1 = mutableListOf("-y", "-i", inputPath).apply {
                addAll(trimArgs)
                addAll(listOf("-vf", "$vfScale,palettegen=stats_mode=diff", "-frames:v", "1", pal))
            }
            val pass2 = mutableListOf("-y", "-i", inputPath).apply {
                addAll(trimArgs)
                addAll(
                    listOf(
                        "-i", pal,
                        "-lavfi", "$vfScale [x]; [x][1:v] paletteuse=dither=bayer:bayer_scale=5:diff_mode=rectangle",
                        "-loop", "0", outputPath,
                    ),
                )
            }
            return FfmpegPlan(listOf(pass1, pass2), isPureCopy = false, description = "Two-pass palette GIF")
        }

        if (target in WRITABLE_AUDIO_TARGETS) {
            val base = mutableListOf("-y", "-i", inputPath).apply {
                addAll(trimArgs)
                addAll(listOf("-vn", "-sn", "-dn"))
            }
            val isAacSource = !hasTrim && media.audioCodec.equals("aac", ignoreCase = true)
            when (target) {
                "m4a" -> {
                    if (isAacSource) base.addAll(listOf("-c:a", "copy"))
                    else base.addAll(listOf("-c:a", "aac", "-b:a", "${br}k"))
                    base.addAll(listOf("-f", "ipod"))
                }
                "aac" -> {
                    if (isAacSource) base.addAll(listOf("-c:a", "copy"))
                    else base.addAll(listOf("-c:a", "aac", "-b:a", "${br}k"))
                    base.addAll(listOf("-f", "adts"))
                }
                "mp3" -> base.addAll(listOf("-c:a", "libmp3lame", "-b:a", "${br}k"))
                "opus" -> base.addAll(listOf("-c:a", "libopus", "-ar", "48000", "-b:a", "${br}k"))
                "flac" -> base.addAll(listOf("-c:a", "flac"))
                "wav" -> base.addAll(listOf("-c:a", "pcm_s16le"))
                "aiff" -> base.addAll(listOf("-c:a", "pcm_s16be", "-f", "aiff"))
            }
            base.add(outputPath)
            return FfmpegPlan(
                commands = listOf(base),
                isPureCopy = isAacSource && (target == "m4a" || target == "aac"),
                description = "Audio extraction (${target.uppercase()})",
            )
        }

        // Container conversion: MP4 / MKV / MOV / WebM
        val copyVideo = !hasTrim && targetSizeMb == null &&
            (media.videoCodec == null || videoFitsContainer(target, media.videoCodec))
        val copyAudio = !hasTrim && targetSizeMb == null &&
            (media.audioCodec == null || audioFitsContainer(target, media.audioCodec))

        val effectiveAudioKbps = if (target == "webm") 96 else (options.bitrateKbps ?: 128)
        val computedTargetKbps = targetSizeMb?.let {
            computeTargetVideoBitrateKbps(it, effectiveDurationSec, effectiveAudioKbps)
        }
        val capHeight = computedTargetKbps?.let { recommendedDownscaleHeight(it, media.height) }

        val args = mutableListOf("-y", "-i", inputPath).apply {
            addAll(trimArgs)
            addAll(listOf("-map", "0:v:0?", "-map", "0:a?"))
        }
        val scaleFilter = if (capHeight != null) {
            "scale=trunc(oh*a/2)*2:min(ih\\,$capHeight):flags=lanczos"
        } else {
            "scale=trunc(iw/2)*2:trunc(ih/2)*2"
        }

        if (copyVideo) {
            args.addAll(listOf("-c:v", "copy"))
            if (media.videoCodec.equals("hevc", true) && target in setOf("mp4", "mov")) {
                args.addAll(listOf("-tag:v:0", "hvc1"))
            }
        } else if (target == "webm") {
            args.addAll(listOf("-c:v", "libvpx-vp9"))
            if (computedTargetKbps != null) {
                args.addAll(listOf("-b:v", "${computedTargetKbps}k", "-maxrate", "${(computedTargetKbps * 1.15).toInt()}k", "-bufsize", "${computedTargetKbps * 2}k"))
            } else {
                val crf = (50 - (q * 0.2)).toInt().coerceIn(20, 48)
                args.addAll(listOf("-b:v", "0", "-crf", crf.toString()))
            }
            args.addAll(
                listOf(
                    "-deadline", "good",
                    "-cpu-used", "4",
                    "-row-mt", "1",
                    "-pix_fmt", "yuv420p",
                    "-vf", scaleFilter,
                ),
            )
        } else {
            val h264Enc = selectLgplH264Encoder(availableEncoders)
            val kbps = computedTargetKbps ?: (800 + q * 45).coerceIn(800, 8000)
            args.addAll(
                listOf(
                    "-c:v", h264Enc,
                    "-b:v", "${kbps}k",
                ),
            )
            if (computedTargetKbps != null) {
                args.addAll(listOf("-maxrate", "${(kbps * 1.15).toInt()}k", "-bufsize", "${kbps * 2}k"))
            }
            args.addAll(
                listOf(
                    "-pix_fmt", "yuv420p",
                    "-vf", scaleFilter,
                ),
            )
        }

        if (copyAudio) {
            args.addAll(listOf("-c:a", "copy"))
        } else if (target == "webm") {
            args.addAll(listOf("-c:a", "libopus", "-b:a", "${effectiveAudioKbps}k"))
        } else {
            args.addAll(listOf("-c:a", "aac", "-b:a", "${effectiveAudioKbps}k"))
        }

        args.addAll(listOf("-map_metadata", "0"))
        if (target in setOf("mp4", "mov")) {
            args.addAll(listOf("-movflags", "+faststart"))
        }
        args.add(outputPath)

        val pureCopy = copyVideo && copyAudio
        val desc = if (pureCopy) "Fast stream copy (-c copy)" else "FFmpeg transcode to ${target.uppercase()}"
        return FfmpegPlan(listOf(args), isPureCopy = pureCopy, description = desc)
    }

    private fun selectLgplH264Encoder(available: Set<String>): String = when {
        "h264_mediacodec" in available -> "h264_mediacodec"
        "libopenh264" in available -> "libopenh264"
        "mpeg4" in available -> "mpeg4"
        else -> "libopenh264"
    }
}

/**
 * Zero-reencode stream copy (`-c copy` equivalent) using Android's MediaExtractor + MediaMuxer
 * for fast container swaps (MP4 <-> MOV, WebM -> WebM).
 */
object FastStreamTransmuxer {
    fun canAttempt(sourceExt: String, targetExt: String): Boolean {
        val src = sourceExt.lowercase()
        val dst = targetExt.lowercase()
        if (src == dst) return false
        return (src in setOf("mp4", "m4v", "mov") && dst in setOf("mp4", "mov")) ||
            (src == "webm" && dst == "webm")
    }

    suspend fun transmux(
        inputFile: File,
        outputFile: File,
        targetFormat: String,
        onProgress: (Float, String) -> Unit,
    ): VideoConversionResult = withContext(Dispatchers.IO) {
        val muxerFormat = when (targetFormat.lowercase()) {
            "mp4", "mov", "m4v" -> MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            "webm" -> MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
            else -> return@withContext VideoConversionResult(
                false,
                null,
                "Container $targetFormat does not support Android MediaMuxer copy",
            )
        }

        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        val tempFile = File(outputFile.parentFile, ".tmp_${outputFile.name}")
        try {
            extractor.setDataSource(inputFile.absolutePath)
            val trackCount = extractor.trackCount
            if (trackCount <= 0) {
                return@withContext VideoConversionResult(false, null, "No media tracks found")
            }

            var totalDurationUs = 0L
            for (i in 0 until trackCount) {
                val fmt = extractor.getTrackFormat(i)
                if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                    totalDurationUs = maxOf(totalDurationUs, fmt.getLong(MediaFormat.KEY_DURATION))
                }
            }

            muxer = MediaMuxer(tempFile.absolutePath, muxerFormat)
            val trackMap = HashMap<Int, Int>()
            for (i in 0 until trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    val dstIndex = muxer.addTrack(fmt)
                    trackMap[i] = dstIndex
                    extractor.selectTrack(i)
                }
            }
            if (trackMap.isEmpty()) {
                return@withContext VideoConversionResult(false, null, "No compatible audio/video tracks")
            }

            muxer.start()
            val buffer = ByteBuffer.allocate(1024 * 1024)
            val bufferInfo = MediaCodec.BufferInfo()

            while (coroutineContext.isActive) {
                bufferInfo.offset = 0
                bufferInfo.size = extractor.readSampleData(buffer, 0)
                if (bufferInfo.size < 0) break

                val sampleTrack = extractor.sampleTrackIndex
                val dstTrack = trackMap[sampleTrack]
                if (dstTrack != null) {
                    bufferInfo.presentationTimeUs = extractor.sampleTime
                    bufferInfo.flags = extractor.sampleFlags
                    muxer.writeSampleData(dstTrack, buffer, bufferInfo)
                    if (totalDurationUs > 0) {
                        val pct = ((bufferInfo.presentationTimeUs.toFloat() / totalDurationUs) * 100f)
                            .coerceIn(0f, 99f)
                        onProgress(pct, "Copying streams (-c copy)…")
                    }
                }
                extractor.advance()
            }

            if (!coroutineContext.isActive) {
                throw CancellationException("Transmux cancelled")
            }

            muxer.stop()
            muxer.release()
            muxer = null

            if (outputFile.exists()) outputFile.delete()
            if (!tempFile.renameTo(outputFile)) {
                tempFile.copyTo(outputFile, overwrite = true)
                tempFile.delete()
            }
            onProgress(100f, "Stream copy complete")
            VideoConversionResult(true, outputFile.absolutePath, "Fast stream copy", usedTransmux = true)
        } catch (ce: CancellationException) {
            tempFile.delete()
            throw ce
        } catch (e: Exception) {
            tempFile.delete()
            VideoConversionResult(false, null, e.message ?: "Fast transmux failed")
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }
}

/**
 * Hardware-accelerated transcoder using Jetpack Media3 Transformer for MP4/MOV/WebM/M4A/AAC.
 */
@UnstableApi
class Media3VideoEngine : VideoTranscoder {
    override val name: String = "Media3 Transformer"

    override suspend fun convert(
        context: Context,
        inputFile: File,
        outputFile: File,
        targetFormat: String,
        options: VideoConversionOptions,
        onProgress: (Float, String) -> Unit,
    ): VideoConversionResult {
        val target = targetFormat.lowercase()
        val srcExt = inputFile.extension.lowercase()

        if (options.preferFastTransmux && FastStreamTransmuxer.canAttempt(srcExt, target)) {
            val fast = FastStreamTransmuxer.transmux(inputFile, outputFile, target, onProgress)
            if (fast.success) return fast
        }

        val audioOnly = target in setOf("m4a", "aac")
        val videoMime = when (target) {
            "mp4", "mov" -> MimeTypes.VIDEO_H264
            "webm" -> MimeTypes.VIDEO_VP9
            else -> null
        }
        val audioMime = when (target) {
            "mp4", "mov", "m4a", "aac" -> MimeTypes.AUDIO_AAC
            "webm" -> MimeTypes.AUDIO_OPUS
            else -> null
        }

        if (!audioOnly && videoMime == null) {
            return VideoConversionResult(false, null, "Delegated to FFmpeg engine")
        }

        val mainHandler = Handler(Looper.getMainLooper())
        val deferred = CompletableDeferred<VideoConversionResult>()
        val tempFile = File(outputFile.parentFile, ".m3_${outputFile.name}")
        var transformerRef: Transformer? = null

        val editedBuilder = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(inputFile)))
        if (audioOnly) {
            editedBuilder.setRemoveVideo(true)
        }
        val editedItem = editedBuilder.build()

        mainHandler.post {
            try {
                val builder = Transformer.Builder(context)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (outputFile.exists()) outputFile.delete()
                            val moved = tempFile.renameTo(outputFile) || run {
                                tempFile.copyTo(outputFile, overwrite = true)
                                tempFile.delete()
                                true
                            }
                            if (moved) {
                                deferred.complete(
                                    VideoConversionResult(
                                        true,
                                        outputFile.absolutePath,
                                        "Hardware-accelerated conversion via Media3",
                                    ),
                                )
                            } else {
                                deferred.complete(
                                    VideoConversionResult(false, null, "Failed to finalize output"),
                                )
                            }
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException,
                        ) {
                            tempFile.delete()
                            deferred.complete(
                                VideoConversionResult(
                                    false,
                                    null,
                                    exportException.message ?: "Media3 export failed",
                                ),
                            )
                        }
                    })

                if (videoMime != null) builder.setVideoMimeType(videoMime)
                if (audioMime != null) builder.setAudioMimeType(audioMime)

                val transformer = builder.build()
                transformerRef = transformer
                transformer.start(editedItem, tempFile.absolutePath)
            } catch (e: Exception) {
                tempFile.delete()
                deferred.complete(
                    VideoConversionResult(false, null, e.message ?: "Failed to start Media3"),
                )
            }
        }

        val holder = ProgressHolder()
        try {
            while (!deferred.isCompleted) {
                if (!coroutineContext.isActive) {
                    mainHandler.post { transformerRef?.cancel() }
                    tempFile.delete()
                    throw CancellationException("Media3 cancelled")
                }
                mainHandler.post {
                    transformerRef?.let { t ->
                        val state = t.getProgress(holder)
                        if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                            onProgress(holder.progress.toFloat(), "Hardware encoding (Media3)…")
                        }
                    }
                }
                delay(200)
            }
            return deferred.await()
        } catch (ce: CancellationException) {
            mainHandler.post { transformerRef?.cancel() }
            tempFile.delete()
            throw ce
        }
    }
}

/**
 * Full LGPL FFmpegKit engine (`dev.ffmpegkit-maintained:ffmpeg-kit-full`, 16 KB aligned).
 * Supports MP4, MKV, MOV, WebM (with `-c copy` priority), AVI input, two-pass palette GIF,
 * and audio extraction to WAV, MP3, FLAC, AIFF, Opus, M4A, AAC.
 */
class FfmpegKitVideoEngine : VideoTranscoder {
    override val name: String = "FFmpegKit Full"

    fun isAvailable(): Boolean = runCatching {
        FFmpegKitConfig.getVersion()
        true
    }.getOrDefault(false)

    private fun probeMedia(inputPath: String): ProbeMediaSummary {
        val infoSession = runCatching { FFprobeKit.getMediaInformation(inputPath) }.getOrNull()
        val info = infoSession?.mediaInformation ?: return ProbeMediaSummary()
        val durationSec = info.duration?.toDoubleOrNull() ?: 0.0
        var videoCodec: String? = null
        var audioCodec: String? = null
        var width = 0
        var height = 0
        for (stream in info.streams.orEmpty()) {
            when (stream.type?.lowercase()) {
                "video" -> if (videoCodec == null) {
                    videoCodec = stream.codec
                    width = stream.width?.toInt() ?: 0
                    height = stream.height?.toInt() ?: 0
                }
                "audio" -> if (audioCodec == null) {
                    audioCodec = stream.codec
                }
            }
        }
        return ProbeMediaSummary(
            videoCodec = videoCodec,
            audioCodec = audioCodec,
            durationMs = (durationSec * 1000.0).toLong(),
            width = width,
            height = height,
        )
    }

    private fun detectEncoders(): Set<String> {
        val session = runCatching { FFmpegKit.execute("-hide_banner -encoders") }.getOrNull()
            ?: return setOf("libopenh264", "mpeg4")
        val text = session.output.orEmpty()
        val found = mutableSetOf<String>()
        for (candidate in listOf("h264_mediacodec", "libopenh264", "mpeg4", "libvpx-vp9", "libopus", "libmp3lame", "aac")) {
            if (text.contains(candidate)) found.add(candidate)
        }
        return found
    }

    override suspend fun convert(
        context: Context,
        inputFile: File,
        outputFile: File,
        targetFormat: String,
        options: VideoConversionOptions,
        onProgress: (Float, String) -> Unit,
    ): VideoConversionResult = withContext(Dispatchers.IO) {
        val paletteFile = File(outputFile.parentFile, ".pal_${outputFile.nameWithoutExtension}.png")
        val tempOut = File(outputFile.parentFile, ".ff_${outputFile.name}")
        try {
            onProgress(2f, "Probing media streams…")
            val media = probeMedia(inputFile.absolutePath)
            val encoders = detectEncoders()
            val plan = FfmpegCommandPlanner.plan(
                inputPath = inputFile.absolutePath,
                outputPath = tempOut.absolutePath,
                targetFormat = targetFormat,
                media = media,
                options = options,
                palettePath = paletteFile.absolutePath,
                availableEncoders = encoders,
            )

            val totalPasses = plan.commands.size
            for ((passIdx, args) in plan.commands.withIndex()) {
                if (!coroutineContext.isActive) {
                    throw CancellationException("FFmpeg cancelled")
                }
                val deferred = CompletableDeferred<Boolean>()
                val passBase = (passIdx.toFloat() / totalPasses) * 100f
                val passSpan = 100f / totalPasses

                val session = FFmpegKit.executeWithArgumentsAsync(
                    args.toTypedArray(),
                    { completedSession ->
                        deferred.complete(ReturnCode.isSuccess(completedSession.returnCode))
                    },
                    { _ -> },
                    { stats ->
                        if (media.durationMs > 0 && stats.time > 0) {
                            val ratio = (stats.time.toFloat() / media.durationMs).coerceIn(0f, 1f)
                            val pct = (passBase + ratio * passSpan).coerceIn(0f, 99f)
                            onProgress(pct, plan.description)
                        }
                    },
                )

                try {
                    while (!deferred.isCompleted) {
                        if (!coroutineContext.isActive) {
                            FFmpegKit.cancel(session.sessionId)
                            throw CancellationException("FFmpeg cancelled")
                        }
                        delay(150)
                    }
                } catch (ce: CancellationException) {
                    FFmpegKit.cancel(session.sessionId)
                    throw ce
                }

                val ok = deferred.await()
                if (!ok) {
                    val failTrace = session.failStackTrace ?: session.logsAsString?.takeLast(300)
                    return@withContext VideoConversionResult(
                        false,
                        null,
                        failTrace ?: "FFmpeg conversion failed",
                    )
                }
            }

            if (!tempOut.isFile) {
                return@withContext VideoConversionResult(false, null, "FFmpeg produced no output file")
            }
            if (outputFile.exists()) outputFile.delete()
            if (!tempOut.renameTo(outputFile)) {
                tempOut.copyTo(outputFile, overwrite = true)
                tempOut.delete()
            }
            onProgress(100f, plan.description)
            VideoConversionResult(
                success = true,
                outputPath = outputFile.absolutePath,
                message = plan.description,
                usedTransmux = plan.isPureCopy,
            )
        } catch (ce: CancellationException) {
            tempOut.delete()
            throw ce
        } catch (e: Exception) {
            tempOut.delete()
            VideoConversionResult(false, null, e.message ?: "FFmpeg error")
        } finally {
            paletteFile.delete()
        }
    }
}

object VideoConversionCoordinator {
    @androidx.annotation.OptIn(UnstableApi::class)
    private val media3 = Media3VideoEngine()
    private val ffmpegKit = FfmpegKitVideoEngine()

    fun isFfmpegKitAvailable(): Boolean = ffmpegKit.isAvailable()

    suspend fun convert(
        context: Context,
        inputFile: File,
        outputFile: File,
        targetFormat: String,
        options: VideoConversionOptions,
        onProgress: (Float, String) -> Unit,
    ): VideoConversionResult {
        val target = targetFormat.lowercase()
        val src = inputFile.extension.lowercase()
        val requiresFfmpegProcessing = (options.trimStartMs ?: 0L) > 0L ||
            options.trimEndMs != null ||
            (options.targetSizeMb ?: 0.0) > 0.0

        // Fast stream copy (-c copy) via MediaMuxer first for MP4<->MOV or WebM<->WebM
        if (!requiresFfmpegProcessing && options.preferFastTransmux && FastStreamTransmuxer.canAttempt(src, target)) {
            val fast = FastStreamTransmuxer.transmux(inputFile, outputFile, target, onProgress)
            if (fast.success) return fast
        }

        // Media3 hardware acceleration when preferred and supported for MP4/MOV/M4A/AAC
        // (including WebM -> MP4 hardware H.264 + AAC transcode via MediaCodec)
        val media3Route = target in setOf("mp4", "mov", "m4a", "aac") &&
            src in setOf("mp4", "m4v", "mov", "3gp", "webm")
        if (!requiresFfmpegProcessing && options.preferMedia3 && media3Route) {
            val res = media3.convert(context, inputFile, outputFile, target, options, onProgress)
            if (res.success) return res
        }

        // Full FFmpegKit engine handles MKV, WebM, AVI, two-pass GIF, all audio extractions,
        // and fallback for any stream combination
        return ffmpegKit.convert(context, inputFile, outputFile, target, options, onProgress)
    }
}
