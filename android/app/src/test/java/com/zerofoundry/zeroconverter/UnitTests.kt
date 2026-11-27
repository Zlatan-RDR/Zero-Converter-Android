package com.zerofoundry.zeroconverter

import com.zerofoundry.zeroconverter.bridge.AppCapabilities
import com.zerofoundry.zeroconverter.bridge.ConversionRoute
import com.zerofoundry.zeroconverter.bridge.FamilyCapabilities
import com.zerofoundry.zeroconverter.bridge.FormatDescriptor
import com.zerofoundry.zeroconverter.data.AppPreferences
import com.zerofoundry.zeroconverter.data.ConversionPreset
import com.zerofoundry.zeroconverter.data.ConversionRepository
import com.zerofoundry.zeroconverter.data.PendingJobInput
import com.zerofoundry.zeroconverter.data.PresetStore
import com.zerofoundry.zeroconverter.data.SafFileHelper
import com.zerofoundry.zeroconverter.data.SafeTrashManager
import com.zerofoundry.zeroconverter.service.FolderSnapshotWatcher
import com.zerofoundry.zeroconverter.service.MagicByteSniffer
import com.zerofoundry.zeroconverter.service.RenameRuleEngine
import com.zerofoundry.zeroconverter.service.SnapshotDetection
import com.zerofoundry.zeroconverter.ui.PermissionUiState
import com.zerofoundry.zeroconverter.ui.UiFormatters
import com.zerofoundry.zeroconverter.update.UpdateChecker
import com.zerofoundry.zeroconverter.video.FastStreamTransmuxer
import com.zerofoundry.zeroconverter.video.FfmpegCommandPlanner
import com.zerofoundry.zeroconverter.video.ProbeMediaSummary
import com.zerofoundry.zeroconverter.video.VideoConversionOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files

class UnitTests {

    @Test
    fun semver_comparison_detects_newer_versions() {
        assertTrue(UpdateChecker.isNewerVersion("v0.1.2", "0.1.1"))
        assertTrue(UpdateChecker.isNewerVersion("v1.0.0", "0.1.1"))
        assertFalse(UpdateChecker.isNewerVersion("v0.1.1", "0.1.1"))
        assertFalse(UpdateChecker.isNewerVersion("v0.1.0", "0.1.1"))
    }

    @Test
    fun rename_modifiers_parse_in_any_order() {
        val m1 = RenameRuleEngine.parseModifiers("photo.webp&@1080+")
        assertEquals("photo.webp", m1.cleanName)
        assertTrue(m1.keepOriginal)
        assertEquals(1080, m1.maxSize)
        assertTrue(m1.askOptions)

        val m2 = RenameRuleEngine.parseModifiers("photo.jpg+@512&")
        assertEquals("photo.jpg", m2.cleanName)
        assertTrue(m2.keepOriginal)
        assertEquals(512, m2.maxSize)
        assertTrue(m2.askOptions)

        val d = RenameRuleEngine.decideFileRename("clip.mp3&")
        assertNotNull(d)
        assertEquals("mp3", d!!.targetFormat)
        assertEquals("clip", d.stem)
        assertTrue(d.modifiers.keepOriginal)
    }

    @Test
    fun rename_folder_decision_and_xor_keep_rule() {
        val folder = RenameRuleEngine.decideFolderRename("Album.jpg&@1080")
        assertNotNull(folder)
        assertEquals("Album", folder!!.cleanFolderName)
        assertEquals("jpg", folder.targetFormat)
        assertTrue(folder.modifiers.keepOriginal)
        assertEquals(1080, folder.modifiers.maxSize)

        val ddsFolder = RenameRuleEngine.decideFolderRename("Textures.dds")
        assertNotNull(ddsFolder)
        assertEquals("Textures", ddsFolder!!.cleanFolderName)
        assertEquals("dds", ddsFolder.targetFormat)

        assertNull(RenameRuleEngine.decideFolderRename(".hidden.jpg"))
        assertNull(RenameRuleEngine.decideFolderRename("NoExtension"))

        // XOR toggle semantics matching ZeroConverter
        assertTrue(RenameRuleEngine.shouldKeepOriginal(globalKeepOriginal = false, markToggleKeep = true))
        assertFalse(RenameRuleEngine.shouldKeepOriginal(globalKeepOriginal = true, markToggleKeep = true))
        assertTrue(RenameRuleEngine.shouldKeepOriginal(globalKeepOriginal = true, markToggleKeep = false))
    }

    @Test
    fun folder_scan_caps_at_2000_and_skips_over_100mb() {
        val tempDir = Files.createTempDirectory("zc_folder_test").toFile()
        try {
            // Create 1 sparse file > 100 MB (fast, no real disk space)
            val huge = File(tempDir, "huge.png")
            RandomAccessFile(huge, "rw").use { it.setLength(RenameRuleEngine.LARGE_FILE_BYTES + 4096) }

            // Create 2005 small PNG files
            for (i in 0 until 2005) {
                File(tempDir, "img_%04d.png".format(i)).writeBytes(byteArrayOf(1, 2, 3))
            }

            val scan = RenameRuleEngine.collectFolderConversionCandidates(tempDir, "webp")
            assertEquals(RenameRuleEngine.MAX_FOLDER_FILES, scan.eligibleFiles.size)
            assertTrue(scan.truncated)
            assertEquals(1, scan.skippedLargeCount)
            assertFalse(scan.eligibleFiles.any { it.name == "huge.png" })
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun safe_trash_lifecycle_move_list_restore_and_empty() {
        val root = Files.createTempDirectory("zc_trash_test").toFile()
        try {
            val trashDir = File(root, ".Trash")
            val mgr = SafeTrashManager(trashDir)
            val src = File(root, "photo.png").apply { writeText("pixel-data") }

            val entry = mgr.moveToTrash(src)
            assertNotNull(entry)
            assertFalse(src.exists())
            assertEquals(1, mgr.listTrash().size)

            assertTrue(mgr.restore(entry!!))
            assertTrue(src.isFile)
            assertEquals("pixel-data", src.readText())
            assertEquals(0, mgr.listTrash().size)

            mgr.moveToTrash(src)
            assertEquals(1, mgr.listTrash().size)
            val emptied = mgr.emptyTrash()
            assertTrue(emptied >= 1)
            assertEquals(0, mgr.listTrash().size)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun ffmpeg_planner_covers_copy_transcode_avi_gif_and_all_audio_targets() {
        val h264Aac = ProbeMediaSummary(videoCodec = "h264", audioCodec = "aac", durationMs = 5000L)
        val aviSource = ProbeMediaSummary(videoCodec = "mpeg4", audioCodec = "mp3", durationMs = 5000L)

        // MP4 <-> MKV <-> MOV copy streams without re-encoding
        for (container in listOf("mp4", "mkv", "mov")) {
            val plan = FfmpegCommandPlanner.plan(
                "/in/clip.mp4",
                "/out/clip.$container",
                container,
                h264Aac,
                VideoConversionOptions(),
            )
            assertTrue("Expected pure stream copy for $container", plan.isPureCopy)
            assertTrue(plan.commands.single().contains("copy"))
        }

        // WebM re-encodes H264/AAC to VP9 + Opus
        val webmPlan = FfmpegCommandPlanner.plan(
            "/in/clip.mp4",
            "/out/clip.webm",
            "webm",
            h264Aac,
            VideoConversionOptions(),
        )
        assertFalse(webmPlan.isPureCopy)
        assertTrue(webmPlan.commands.single().contains("libvpx-vp9"))
        assertTrue(webmPlan.commands.single().contains("libopus"))

        // AVI input -> MKV pure copy
        val aviToMkv = FfmpegCommandPlanner.plan(
            "/in/old.avi",
            "/out/old.mkv",
            "mkv",
            aviSource,
            VideoConversionOptions(),
        )
        assertTrue(aviToMkv.isPureCopy)

        // Two-pass palette GIF
        val gifPlan = FfmpegCommandPlanner.plan(
            "/in/clip.mp4",
            "/out/clip.gif",
            "gif",
            h264Aac,
            VideoConversionOptions(),
            palettePath = "/tmp/pal.png",
        )
        assertEquals(2, gifPlan.commands.size)
        assertTrue(gifPlan.commands[0].any { it.contains("palettegen") })
        assertTrue(gifPlan.commands[1].any { it.contains("paletteuse") })

        // All 7 audio extraction targets
        val expectedCodecs = mapOf(
            "wav" to "pcm_s16le",
            "mp3" to "libmp3lame",
            "flac" to "flac",
            "aiff" to "pcm_s16be",
            "opus" to "libopus",
            "m4a" to "copy", // aac input copies directly into ipod/m4a
            "aac" to "copy", // aac input copies directly into adts/aac
        )
        for ((target, expected) in expectedCodecs) {
            val plan = FfmpegCommandPlanner.plan(
                "/in/clip.mp4",
                "/out/audio.$target",
                target,
                h264Aac,
                VideoConversionOptions(bitrateKbps = 192),
            )
            assertTrue("Missing $expected for $target", plan.commands.single().contains(expected))
        }
    }

    @Test
    fun fast_transmuxer_supports_container_swaps() {
        assertTrue(FastStreamTransmuxer.canAttempt("mp4", "mov"))
        assertTrue(FastStreamTransmuxer.canAttempt("mov", "mp4"))
        assertFalse(FastStreamTransmuxer.canAttempt("mp4", "mp4"))
        assertFalse(FastStreamTransmuxer.canAttempt("avi", "mp4"))
    }

    @Test
    fun capabilities_intersect_shared_outputs() {
        val caps = AppCapabilities(
            families = listOf(
                FamilyCapabilities(
                    family = "image",
                    descriptors = listOf(
                        FormatDescriptor("png", "png", emptyList(), true, true),
                        FormatDescriptor("jpg", "jpg", listOf("jpeg"), true, true),
                    ),
                    routes = listOf(
                        ConversionRoute("png", listOf("jpg", "webp", "pdf")),
                        ConversionRoute("jpg", listOf("png", "webp", "pdf")),
                    ),
                ),
            ),
        )
        val shared = caps.sharedOutputs(listOf("image" to "png", "image" to "jpeg"))
        assertEquals(listOf("pdf", "webp"), shared)
    }

    @Test
    fun mime_type_fallbacks_work_without_android_map() {
        assertEquals("image/webp", SafFileHelper.guessMimeType("webp"))
        assertEquals("image/avif", SafFileHelper.guessMimeType("avif"))
        assertEquals("audio/opus", SafFileHelper.guessMimeType("opus"))
    }

    @Test
    fun conversion_repository_tracks_lifecycle_without_deadlock() {
        ConversionRepository.clearTerminal()
        val batch = ConversionRepository.createClientBatch(
            items = listOf(
                PendingJobInput(
                    inputPath = "/tmp/photo.jpg",
                    displayName = "photo.jpg",
                    outputFormat = "pdf",
                    family = "image",
                    optionsJson = "{}",
                ),
            ),
            queuedMessage = "Queued",
        )
        val cid = batch.first().clientJobId
        assertTrue(ConversionRepository.hasActiveJobs())
        assertEquals("Queued", ConversionRepository.findJob(cid)?.status)

        ConversionRepository.bindJobIds(mapOf(cid to "real-uuid-1"))
        ConversionRepository.updateProgress("real-uuid-1", "Executing", "Converting...", 55f)
        val running = ConversionRepository.findJob("real-uuid-1")!!
        assertEquals("Running", running.status)
        assertEquals(55f, running.percent ?: 0f, 0.01f)

        ConversionRepository.markCompleted(
            id = "real-uuid-1",
            outputPathOrUri = "content://media/external/file/42",
            message = "Done",
            inputBytes = 1024L,
            outputBytes = 2048L,
        )
        val done = ConversionRepository.findJob("real-uuid-1")!!
        assertEquals("Completed", done.status)
        assertEquals("content://media/external/file/42", done.outputPathOrUri)
        assertFalse(ConversionRepository.hasActiveJobs())
        ConversionRepository.clearTerminal()
    }

    @Test
    fun folder_snapshot_watcher_detects_folder_rename_and_restores_name() {
        val tempRoot = Files.createTempDirectory("zc_snap_folder_test").toFile()
        try {
            val testFolder = File(tempRoot, "test").apply { mkdirs() }
            val img = File(testFolder, "photo.jpg")
            img.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10))

            val watcher = FolderSnapshotWatcher(cooldownMs = 3_000L)
            watcher.seed(listOf(tempRoot))

            val renamedFolder = File(tempRoot, "test.webp")
            assertTrue(testFolder.renameTo(renamedFolder))

            val detections = watcher.pollOnce(listOf(tempRoot), nowMs = 1_000L)
            assertEquals(1, detections.size)
            val det = detections.single() as SnapshotDetection.FolderRenamed
            assertEquals("test.webp", det.folder.name)
            assertEquals("webp", det.decision.targetFormat)
            assertEquals("test", det.decision.cleanFolderName)

            // Polling again immediately while inFlight must not duplicate
            assertTrue(watcher.pollOnce(listOf(tempRoot), nowMs = 1_500L).isEmpty())

            // Simulating restore back to original name and clearing in-flight
            val restoredFolder = File(tempRoot, det.decision.cleanFolderName)
            assertTrue(renamedFolder.renameTo(restoredFolder))
            watcher.clearInFlight(det.folder.absolutePath, nowMs = 2_000L)
            assertTrue(restoredFolder.isDirectory)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun folder_snapshot_watcher_detects_file_rename_via_magic_bytes() {
        val tempRoot = Files.createTempDirectory("zc_snap_file_test").toFile()
        try {
            val orig = File(tempRoot, "avatar.jpg")
            orig.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10))
            assertEquals("jpg", MagicByteSniffer.sniffFile(orig))

            val watcher = FolderSnapshotWatcher(cooldownMs = 3_000L)
            watcher.seed(listOf(tempRoot))

            val renamed = File(tempRoot, "avatar.webp")
            assertTrue(orig.renameTo(renamed))

            val detections = watcher.pollOnce(listOf(tempRoot), nowMs = 1_000L)
            assertEquals(1, detections.size)
            val det = detections.single() as SnapshotDetection.FileRenamed
            assertEquals("jpg", det.detectedFormat)
            assertEquals("webp", det.decision.targetFormat)
            assertEquals("avatar", det.decision.stem)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun ffmpeg_planner_never_uses_gpl_encoders_for_mp4_routes() {
        val vp8Opus = ProbeMediaSummary(videoCodec = "vp8", audioCodec = "opus", width = 1280, height = 720, durationMs = 5000L)
        val aviLegacy = ProbeMediaSummary(videoCodec = "msmpeg4v3", audioCodec = "mp3", width = 1280, height = 720, durationMs = 5000L)

        val webmToMp4 = FfmpegCommandPlanner.plan(
            inputPath = "/in/clip.webm",
            outputPath = "/out/clip.mp4",
            targetFormat = "mp4",
            media = vp8Opus,
            options = VideoConversionOptions(quality = 80),
            availableEncoders = setOf("h264_mediacodec", "libopenh264", "mpeg4"),
        )
        val aviToMp4 = FfmpegCommandPlanner.plan(
            inputPath = "/in/clip.avi",
            outputPath = "/out/clip.mp4",
            targetFormat = "mp4",
            media = aviLegacy,
            options = VideoConversionOptions(quality = 80),
            availableEncoders = setOf("libopenh264", "mpeg4"),
        )

        val allTokens = (webmToMp4.commands.flatten() + aviToMp4.commands.flatten())
        assertFalse(allTokens.contains("libx264"))
        assertFalse(allTokens.contains("libx265"))
        assertTrue(webmToMp4.commands.single().contains("h264_mediacodec"))
        assertTrue(aviToMp4.commands.single().contains("libopenh264"))
    }

    @Test
    fun safe_trash_list_does_not_throw_without_write_permission() {
        val tempRoot = Files.createTempDirectory("zc_trash_ro_test").toFile()
        try {
            // Case 1: uncreatable child under a regular file (simulates denied mkdir/write)
            val regularFile = File(tempRoot, "not_a_dir").apply { writeText("x") }
            val blockedTrash = SafeTrashManager(File(regularFile, ".Trash"))
            assertTrue(blockedTrash.listTrash().isEmpty())
            assertNull(blockedTrash.moveToTrash(regularFile))
            assertEquals(0, blockedTrash.emptyTrash())

            // Case 2: existing directory with stale index & denied write permission (Android 11+ pre-grant):
            // listTrash must NOT call saveIndex() and must return emptyList() without throwing.
            val existingDir = File(tempRoot, "existing_trash").apply { mkdirs() }
            val indexFile = File(existingDir, ".zc_trash_index.json")
            val staleJson =
                """[{"id":"1","original_path":"/no/such/a.jpg","original_name":"a.jpg","trashed_path":"/no/such/trashed.jpg","size_bytes":10,"trashed_at_ms":100}]"""
            indexFile.writeText(staleJson)

            val deniedTrash = SafeTrashManager(existingDir) { false }
            assertTrue(deniedTrash.listTrash().isEmpty())
            assertEquals(staleJson, indexFile.readText())
            assertNull(deniedTrash.moveToTrash(regularFile))
            assertEquals(0, deniedTrash.emptyTrash())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun folder_rename_moves_originals_to_trash_when_keep_original_false() {
        val tempRoot = Files.createTempDirectory("zc_folder_trash_test").toFile()
        val trashDir = File(tempRoot, ".Trash")
        val trashManager = SafeTrashManager(trashDir) { true }
        try {
            val watchRoot = File(tempRoot, "Download").apply { mkdirs() }
            val testFolder = File(watchRoot, "test").apply { mkdirs() }
            val jpgMagic = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10)
            val orig1 = File(testFolder, "a.jpg").apply { writeBytes(jpgMagic) }
            val orig2 = File(testFolder, "b.jpg").apply { writeBytes(jpgMagic) }

            val watcher = FolderSnapshotWatcher(cooldownMs = 3_000L)
            watcher.seed(listOf(watchRoot))

            val renamedFolder = File(watchRoot, "test.webp")
            assertTrue(testFolder.renameTo(renamedFolder))

            val detection = watcher.pollOnce(listOf(watchRoot), nowMs = 1_000L)
                .single() as SnapshotDetection.FolderRenamed
            val restoredFolder = File(watchRoot, detection.decision.cleanFolderName)
            assertTrue(renamedFolder.renameTo(restoredFolder))

            val keepOriginal = RenameRuleEngine.shouldKeepOriginal(
                globalKeepOriginal = false,
                markToggleKeep = detection.decision.modifiers.keepOriginal,
            )
            assertFalse(keepOriginal)

            val scan = RenameRuleEngine.collectFolderConversionCandidates(restoredFolder, detection.decision.targetFormat)
            assertEquals(2, scan.eligibleFiles.size)

            // Simulate verified WebP outputs written inside restoredFolder and post-conversion Trash move
            for (src in scan.eligibleFiles) {
                val outWebp = File(restoredFolder, "${src.nameWithoutExtension}.${detection.decision.targetFormat}")
                outWebp.writeBytes("RIFF\u0000\u0000\u0000\u0000WEBP".toByteArray())
                assertTrue(trashManager.trashOriginalIfVerified(outWebp, src, keepOriginal))
            }

            val remainingNames = restoredFolder.listFiles()?.map { it.name }?.sorted()
            assertEquals(listOf("a.webp", "b.webp"), remainingNames)
            val trashedNames = trashManager.listTrash().map { it.originalName }.sorted()
            assertEquals(listOf("a.jpg", "b.jpg"), trashedNames)
            assertFalse(orig1.exists())
            assertFalse(orig2.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun preset_store_roundtrips_custom_presets_and_ignores_invalid() {
        val custom = listOf(
            ConversionPreset(id = "c1", name = "Social WebP", targetFormat = "webp", maxEdge = 1080, quality = 82, isBuiltIn = false),
            ConversionPreset(id = "c2", name = "Podcast MP3", targetFormat = "mp3", maxEdge = null, quality = 90, isBuiltIn = false),
            ConversionPreset(id = "b1", name = "BuiltInIgnored", targetFormat = "gif", isBuiltIn = true),
        )
        val encoded = PresetStore.encodeCustomPresets(custom)
        val decoded = PresetStore.decodeCustomPresets(encoded)
        assertEquals(2, decoded.size)
        assertEquals("c1", decoded[0].id)
        assertEquals("Social WebP", decoded[0].name)
        assertEquals("webp", decoded[0].targetFormat)
        assertEquals(1080, decoded[0].maxEdge)
        assertEquals(82, decoded[0].quality)
        assertFalse(decoded[0].isBuiltIn)

        assertEquals("c2", decoded[1].id)
        assertNull(decoded[1].maxEdge)
        assertTrue(PresetStore.decodeCustomPresets("not-json").isEmpty())
        assertTrue(PresetStore.decodeCustomPresets("").isEmpty())
    }

    @Test
    fun onboarding_and_permission_defaults_safe_on_first_launch() {
        val freshPrefs = AppPreferences()
        assertFalse(freshPrefs.onboardingCompleted)
        assertTrue(freshPrefs.customPresets.isEmpty())

        val permState = PermissionUiState(
            notificationsGranted = false,
            allFilesGranted = false,
            batteryExemptGranted = false,
        )
        assertFalse(permState.notificationsGranted)
        assertFalse(permState.allFilesGranted)
        assertFalse(permState.batteryExemptGranted)
    }

    @Test
    fun video_trim_and_target_size_bitrate_use_lgpl_codecs_without_x264() {
        val h264Aac = ProbeMediaSummary(
            videoCodec = "h264",
            audioCodec = "aac",
            durationMs = 60_000L,
            width = 1920,
            height = 1080,
        )

        // ((8 * 8192 * 0.92) / 30) - 128 = 2009 - 128 = 1881 kbps
        val kbps30s = FfmpegCommandPlanner.computeTargetVideoBitrateKbps(
            targetSizeMb = 8.0,
            durationSec = 30.0,
            audioBitrateKbps = 128,
        )
        assertEquals(1881, kbps30s)

        // Floor clamp at 150 kbps for long clips
        val floorKbps = FfmpegCommandPlanner.computeTargetVideoBitrateKbps(
            targetSizeMb = 8.0,
            durationSec = 600.0,
            audioBitrateKbps = 128,
        )
        assertEquals(150, floorKbps)
        assertEquals(480, FfmpegCommandPlanner.recommendedDownscaleHeight(400, 1080))

        val trimmedCompressedPlan = FfmpegCommandPlanner.plan(
            inputPath = "/in/sample.mp4",
            outputPath = "/out/sample.mp4",
            targetFormat = "mp4",
            media = h264Aac,
            options = VideoConversionOptions(
                trimStartMs = 5_000L,
                trimEndMs = 35_000L,
                targetSizeMb = 8.0,
            ),
            availableEncoders = setOf("h264_mediacodec", "libopenh264", "mpeg4"),
        )
        val cmd = trimmedCompressedPlan.commands.single()
        assertFalse(trimmedCompressedPlan.isPureCopy)
        assertFalse(cmd.contains("libx264"))
        assertFalse(cmd.contains("libx265"))
        assertTrue(cmd.contains("-ss"))
        assertTrue(cmd.contains("5.000"))
        assertTrue(cmd.contains("-to"))
        assertTrue(cmd.contains("35.000"))
        assertTrue(cmd.contains("h264_mediacodec"))
        assertTrue(cmd.contains("${kbps30s}k"))
    }

    @Test
    fun saf_folder_cleanup_and_duration_formatting_work() {
        assertEquals(
            "خاص بتطبيق التحويل",
            UiFormatters.cleanSafFolderDisplay(
                "content://com.android.externalstorage.documents/tree/primary%3A%D8%AE%D8%A7%D8%B5%20%D8%A8%D8%AA%D8%B7%D8%A8%D9%8A%D9%82%20%D8%A7%D9%84%D8%AA%D8%AD%D9%88%D9%8A%D9%84",
            ),
        )
        assertEquals("Download/Zero", UiFormatters.cleanSafFolderDisplay("home:Download/Zero"))
        assertEquals("Movies/Clips", UiFormatters.cleanSafFolderDisplay("raw:/storage/emulated/0/Movies/Clips"))
        assertEquals("00:05", UiFormatters.formatDurationMmSs(5_000L))
        assertEquals("02:05", UiFormatters.formatDurationMmSs(125_000L))
        assertEquals("1:01:05", UiFormatters.formatDurationMmSs(3_665_000L))

        assertEquals(R.string.zc_status_completed, UiFormatters.resolveJobStatusRes("Completed"))
        assertEquals(R.string.zc_status_queued, UiFormatters.resolveJobStatusRes("Queued"))
        assertEquals(R.string.zc_status_running, UiFormatters.resolveJobStatusRes("Running"))
        assertEquals(R.string.zc_status_failed, UiFormatters.resolveJobStatusRes("Failed"))
        assertEquals(R.string.zc_status_cancelled, UiFormatters.resolveJobStatusRes("Cancelled"))

        assertEquals(R.string.msg_image_completed, UiFormatters.resolveJobMessageSpec("Image conversion completed successfully")?.resId)
        assertEquals(R.string.msg_fast_stream_copy, UiFormatters.resolveJobMessageSpec("Fast stream copy")?.resId)
        assertEquals(R.string.msg_two_pass_gif, UiFormatters.resolveJobMessageSpec("Two-pass palette GIF")?.resId)
        val audioSpec = UiFormatters.resolveJobMessageSpec("Audio extraction (MP3)")
        assertEquals(R.string.msg_audio_extraction, audioSpec?.resId)
        assertEquals("MP3", audioSpec?.formatArg)
    }

    @Test
    fun update_checker_selects_matching_abi_release_apk() {
        val assets = listOf(
            "ZeroConverter-v0.3.0-arm32-release.apk" to "https://example.com/arm32.apk",
            "ZeroConverter-v0.3.0-arm64-release.apk" to "https://example.com/arm64.apk",
            "SHA256SUMS.txt" to "https://example.com/SHA256SUMS.txt",
        )
        assertEquals(
            "https://example.com/arm64.apk",
            UpdateChecker.selectReleaseApkAsset(assets, arrayOf("arm64-v8a", "armeabi-v7a")),
        )
        assertEquals(
            "https://example.com/arm32.apk",
            UpdateChecker.selectReleaseApkAsset(assets, arrayOf("armeabi-v7a", "armeabi")),
        )
    }
}
