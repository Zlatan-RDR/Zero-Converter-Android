package com.zerofoundry.zeroconverter.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.os.FileObserver
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.zerofoundry.zeroconverter.MainActivity
import com.zerofoundry.zeroconverter.R
import com.zerofoundry.zeroconverter.bridge.NativeEngine
import com.zerofoundry.zeroconverter.data.AppSettingsRepository
import com.zerofoundry.zeroconverter.data.ConversionRepository
import com.zerofoundry.zeroconverter.data.PendingJobInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Dual-mode Rename-to-Convert background service resilient to Android 11-16 FUSE / HyperOS:
 * 1) `FileObserver` (`MOVED_TO | CLOSE_WRITE | CREATE`) across watched roots & subdirectories
 * 2) Lightweight `FolderSnapshotWatcher` (1.5s polling diff) catching file-manager renames missed by inotify
 *
 * Supports:
 * - File renames with Magic-Byte content sniffing (`Download/photo.jpg` -> `Download/photo.webp`)
 * - Folder renames (`Download/test` -> `Download/test.webp`: converts up to 2,000 files, skips >100 MB, restores `Download/test`)
 * - Modifiers in any order (`&`, `@N`, `+`)
 * - Safe Trash (`Documents/ZeroConverter/.Trash`) when keeping originals is OFF
 */
class FolderWatchService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val observers = ConcurrentHashMap<String, FileObserver>()
    private val snapshotWatcher = FolderSnapshotWatcher(ignoredDirPredicate = { isIgnoredDirectory(it) })
    private val recentlyHandled = ConcurrentHashMap<String, Long>()
    private var pollJob: Job? = null
    private lateinit var settings: AppSettingsRepository

    override fun onCreate() {
        super.onCreate()
        settings = AppSettingsRepository(applicationContext)
        ensureChannel()
        scope.launch {
            runCatching { NativeEngine.init() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopMonitoring()
            _isRunning.value = false
            _observedDirCount.value = 0
            RenameWatchTileService.requestSync(applicationContext)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        // Always call startForeground immediately on Main thread with a valid notification
        val initialCount = settings.currentPreferences().effectiveWatchFolders().size
        val notification = buildWatchNotification(initialCount)
        startTypedForeground(notification)
        _isRunning.value = true
        _lastError.value = null
        RenameWatchTileService.requestSync(applicationContext)

        scope.launch {
            runCatching { NativeEngine.init() }
            startDualMonitoring()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopMonitoring()
        _isRunning.value = false
        _observedDirCount.value = 0
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startTypedForeground(notification: Notification) {
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            }
            else -> {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
    }

    private fun startDualMonitoring() {
        if (!AppSettingsRepository.hasAllFilesAccess()) {
            val msg = "All-Files Access permission required"
            _lastError.value = msg
            updateWatchNotification(0, msg)
            return
        }

        val roots = settings.currentPreferences().effectiveWatchFolders()
            .map(::File)
            .filter { it.isDirectory }
        if (roots.isEmpty()) {
            val msg = "No accessible watched folders found"
            _lastError.value = msg
            updateWatchNotification(0, msg)
            return
        }

        _lastError.value = null
        snapshotWatcher.seed(roots)
        rebuildObservers(roots)
        _observedDirCount.value = roots.size
        updateWatchNotification(roots.size, null)

        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                delay(POLL_INTERVAL_MS)
                val detections = runCatching { snapshotWatcher.pollOnce(roots) }
                    .onFailure { _lastError.value = it.message ?: "Snapshot poll error" }
                    .getOrDefault(emptyList())

                for (detection in detections) {
                    when (detection) {
                        is SnapshotDetection.FolderRenamed -> {
                            launch {
                                try {
                                    handleFolderRename(
                                        parentDir = detection.parentDir,
                                        renamedFolder = detection.folder,
                                        decision = detection.decision,
                                    )
                                } finally {
                                    snapshotWatcher.clearInFlight(detection.folder.absolutePath)
                                }
                            }
                        }

                        is SnapshotDetection.FileRenamed -> {
                            launch {
                                try {
                                    handleFileRename(
                                        parentDir = detection.parentDir,
                                        file = detection.file,
                                        detectedFormat = detection.detectedFormat,
                                        decision = detection.decision,
                                    )
                                } finally {
                                    snapshotWatcher.clearInFlight(detection.file.absolutePath)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun stopMonitoring() {
        pollJob?.cancel()
        pollJob = null
        stopAllObservers()
    }

    private fun rebuildObservers(roots: List<File>) {
        stopAllObservers()
        for (root in roots) {
            registerRecursive(root)
        }
    }

    private fun isIgnoredDirectory(dir: File): Boolean {
        val name = dir.name
        if (name.startsWith(".") || name.startsWith("zero_tmp_") || name == "Android") return true
        @Suppress("DEPRECATION")
        val zcOutput = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            "ZeroConverter",
        ).absolutePath
        return dir.absolutePath == zcOutput || dir.absolutePath.startsWith("$zcOutput/")
    }

    private fun registerRecursive(dir: File) {
        if (!dir.isDirectory || isIgnoredDirectory(dir)) return
        if (observers.size >= MAX_OBSERVED_DIRS) return
        val key = dir.absolutePath
        if (observers.containsKey(key)) return

        val mask = FileObserver.MOVED_TO or FileObserver.CLOSE_WRITE or FileObserver.CREATE
        val obs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            object : FileObserver(dir, mask) {
                override fun onEvent(event: Int, path: String?) {
                    onFsEvent(dir, event, path)
                }
            }
        } else {
            @Suppress("DEPRECATION")
            object : FileObserver(dir.absolutePath, mask) {
                override fun onEvent(event: Int, path: String?) {
                    onFsEvent(dir, event, path)
                }
            }
        }
        runCatching {
            obs.startWatching()
            observers[key] = obs
        }

        dir.listFiles()?.forEach { child ->
            if (child.isDirectory) {
                registerRecursive(child)
            }
        }
    }

    private fun stopAllObservers() {
        observers.values.forEach { runCatching { it.stopWatching() } }
        observers.clear()
    }

    private fun onFsEvent(parentDir: File, event: Int, relativeName: String?) {
        val name = relativeName ?: return
        if (name.startsWith(".") || name.startsWith("zero_tmp_") || name.startsWith(".tmp_")) return
        val entry = File(parentDir, name)
        if (!entry.exists()) return

        val now = System.currentTimeMillis()
        val prev = recentlyHandled.put(entry.absolutePath, now)
        if (prev != null && now - prev < 1500L) return

        if (entry.isDirectory) {
            if ((event and FileObserver.MOVED_TO) != 0 || (event and FileObserver.CREATE) != 0) {
                val folderDecision = RenameRuleEngine.decideFolderRename(entry.name)
                if (folderDecision != null) {
                    snapshotWatcher.markInFlight(entry.absolutePath)
                    scope.launch {
                        try {
                            handleFolderRename(parentDir, entry, folderDecision)
                        } finally {
                            snapshotWatcher.clearInFlight(entry.absolutePath)
                        }
                    }
                    return
                }
            }
            registerRecursive(entry)
            return
        }

        if (entry.isFile && ((event and FileObserver.MOVED_TO) != 0 || (event and FileObserver.CLOSE_WRITE) != 0)) {
            val fileDecision = RenameRuleEngine.decideFileRename(entry.name) ?: return
            snapshotWatcher.markInFlight(entry.absolutePath)
            scope.launch {
                try {
                    val sniffed = MagicByteSniffer.sniffFile(entry) ?: return@launch
                    val trueExt = RenameRuleEngine.canonicalExt(sniffed)
                    val isSameWithoutMarks = trueExt == fileDecision.targetFormat &&
                        !fileDecision.modifiers.any() &&
                        !(trueExt == "mp4" && fileDecision.targetFormat == "m4a")
                    if (!isSameWithoutMarks) {
                        handleFileRename(parentDir, entry, trueExt, fileDecision)
                    }
                } finally {
                    snapshotWatcher.clearInFlight(entry.absolutePath)
                }
            }
        }
    }

    private fun handleFileRename(
        parentDir: File,
        file: File,
        detectedFormat: String,
        decision: FileRenameDecision,
    ) {
        if (isIgnoredDirectory(parentDir)) return
        val family = MagicByteSniffer.familyOf(detectedFormat)
        if (family == "unknown") return

        if (decision.modifiers.askOptions) {
            _lastEvent.value = "${file.name} (${detectedFormat.uppercase()} → ${decision.targetFormat.uppercase()} +)"
            postQuickOptionsNotification(file.absolutePath, decision.targetFormat, decision.modifiers.maxSize)
            return
        }

        val keepOriginal = RenameRuleEngine.shouldKeepOriginal(
            globalKeepOriginal = settings.currentPreferences().keepOriginal,
            markToggleKeep = decision.modifiers.keepOriginal,
        )

        // Restore true-extension filename first so core probes & executes cleanly,
        // and reserve the expected output name in snapshot cooldown so it won't re-trigger.
        val expectedOutput = File(parentDir, "${decision.stem}.${decision.targetFormat}")
        snapshotWatcher.markCooldown(expectedOutput.absolutePath)

        val restoredSource = File(parentDir, "${decision.stem}.$detectedFormat")
        snapshotWatcher.markCooldown(restoredSource.absolutePath)
        val inputForConversion = if (!restoredSource.exists() && file.renameTo(restoredSource)) {
            recentlyHandled[restoredSource.absolutePath] = System.currentTimeMillis()
            restoredSource
        } else {
            file
        }

        val isLarge = inputForConversion.length() > RenameRuleEngine.LARGE_FILE_BYTES
        val options = JSONObject().apply {
            put("quality", 90)
            put("confirm_large", !isLarge)
            if (decision.modifiers.maxSize != null) {
                put("longest_edge", decision.modifiers.maxSize)
            }
        }
        val origRealPath = if (!keepOriginal) inputForConversion.absolutePath else null
        val dispatchItems = ConversionRepository.createClientBatch(
            items = listOf(
                PendingJobInput(
                    inputPath = inputForConversion.absolutePath,
                    displayName = inputForConversion.name,
                    outputFormat = decision.targetFormat,
                    family = family,
                    originalRealPath = origRealPath,
                    optionsJson = options.toString(),
                    outputDirectoryOverride = parentDir.absolutePath,
                ),
            ),
            queuedMessage = getString(R.string.zc_status_queued),
        )
        val d = dispatchItems.first()
        val item = JSONObject().apply {
            put("client_job_id", d.clientJobId)
            put("input_path", d.inputPath)
            put("output_format", d.outputFormat)
            put("family", d.family)
            put("output_dir_override", parentDir.absolutePath)
            if (origRealPath != null) {
                put("original_real_path", origRealPath)
            }
            put("options", options)
        }
        _lastEvent.value = "${file.name} (${detectedFormat.uppercase()} → ${decision.targetFormat.uppercase()})"
        ConversionForegroundService.startBatch(
            applicationContext,
            JSONObject().put("items", JSONArray().put(item)).toString(),
        )
    }

    private fun handleFolderRename(
        parentDir: File,
        renamedFolder: File,
        decision: FolderRenameDecision,
    ) {
        val restoredFolder = File(parentDir, decision.cleanFolderName)
        snapshotWatcher.markCooldown(restoredFolder.absolutePath)
        val workingFolder = if (!restoredFolder.exists() && renamedFolder.renameTo(restoredFolder)) {
            recentlyHandled[restoredFolder.absolutePath] = System.currentTimeMillis()
            restoredFolder
        } else {
            renamedFolder
        }
        registerRecursive(workingFolder)

        val scan = RenameRuleEngine.collectFolderConversionCandidates(
            folder = workingFolder,
            targetFormat = decision.targetFormat,
        )
        if (scan.eligibleFiles.isEmpty()) {
            _lastEvent.value = "${renamedFolder.name} → ${decision.cleanFolderName} (0 files)"
            return
        }

        val keepOriginal = RenameRuleEngine.shouldKeepOriginal(
            globalKeepOriginal = settings.currentPreferences().keepOriginal,
            markToggleKeep = decision.modifiers.keepOriginal,
        )

        val options = JSONObject().apply {
            put("quality", 90)
            put("confirm_large", true)
            if (decision.modifiers.maxSize != null) {
                put("longest_edge", decision.modifiers.maxSize)
            }
        }
        val pendingInputs = scan.eligibleFiles.mapNotNull { f ->
            val sniffed = MagicByteSniffer.sniffFile(f) ?: RenameRuleEngine.canonicalExt(f.extension)
            val family = MagicByteSniffer.familyOf(sniffed)
            if (family == "unknown") return@mapNotNull null
            val outFolder = f.parentFile?.absolutePath ?: workingFolder.absolutePath
            snapshotWatcher.markCooldown(File(outFolder, "${f.nameWithoutExtension}.${decision.targetFormat}").absolutePath)
            PendingJobInput(
                inputPath = f.absolutePath,
                displayName = f.name,
                outputFormat = decision.targetFormat,
                family = family,
                originalRealPath = if (!keepOriginal) f.absolutePath else null,
                optionsJson = options.toString(),
                outputDirectoryOverride = outFolder,
            )
        }
        if (pendingInputs.isEmpty()) return

        _lastEvent.value = "${renamedFolder.name} → ${decision.cleanFolderName} (${pendingInputs.size} files)"
        val dispatchItems = ConversionRepository.createClientBatch(
            items = pendingInputs,
            queuedMessage = getString(R.string.zc_status_queued),
        )
        val arr = JSONArray()
        for (d in dispatchItems) {
            arr.put(
                JSONObject().apply {
                    put("client_job_id", d.clientJobId)
                    put("input_path", d.inputPath)
                    put("output_format", d.outputFormat)
                    put("family", d.family)
                    d.outputDirectoryOverride?.let { put("output_dir_override", it) }
                    d.originalRealPath?.let { put("original_real_path", it) }
                    put("options", options)
                },
            )
        }
        ConversionForegroundService.startBatch(
            applicationContext,
            JSONObject().put("items", arr).toString(),
        )
    }

    private fun postQuickOptionsNotification(path: String, target: String, maxSize: Int?) {
        val intent = Intent(this, MainActivity::class.java).apply {
            action = MainActivity.ACTION_QUICK_OPTIONS
            putExtra(MainActivity.EXTRA_QUICK_PATH, path)
            putExtra(MainActivity.EXTRA_QUICK_TARGET, target)
            if (maxSize != null) putExtra(MainActivity.EXTRA_QUICK_MAX_SIZE, maxSize)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            path.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val nm = getSystemService(NotificationManager::class.java)
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentTitle(getString(R.string.quick_options_prompt, File(path).name))
            .setContentText("-> ${target.uppercase()}")
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        nm.notify(path.hashCode(), notif)
    }

    private fun updateWatchNotification(folderCount: Int, errorText: String?) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildWatchNotification(folderCount, errorText))
    }

    private fun buildWatchNotification(folderCount: Int, errorText: String? = null): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            0,
            Intent(this, FolderWatchService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val body = errorText ?: getString(R.string.rename_watching_count, folderCount)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle(getString(R.string.zc_settings_renametitle))
            .setContentText(body)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openIntent)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.zc_settings_stopwatching),
                stopIntent,
            )
            .build()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.watch_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    companion object {
        private const val POLL_INTERVAL_MS = 1500L
        private const val MAX_OBSERVED_DIRS = 256
        private const val CHANNEL_ID = "zc_folder_watch_v2"
        private const val NOTIFICATION_ID = 2001
        const val ACTION_START = "com.zerofoundry.zeroconverter.action.WATCH_START"
        const val ACTION_STOP = "com.zerofoundry.zeroconverter.action.WATCH_STOP"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _lastEvent = MutableStateFlow<String?>(null)
        val lastEvent: StateFlow<String?> = _lastEvent.asStateFlow()

        private val _lastError = MutableStateFlow<String?>(null)
        val lastError: StateFlow<String?> = _lastError.asStateFlow()

        private val _observedDirCount = MutableStateFlow(0)
        val observedDirCount: StateFlow<Int> = _observedDirCount.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, FolderWatchService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, FolderWatchService::class.java).apply { action = ACTION_STOP },
            )
        }
    }
}
