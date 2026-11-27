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
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.zerofoundry.zeroconverter.MainActivity
import com.zerofoundry.zeroconverter.R
import com.zerofoundry.zeroconverter.bridge.ConversionSubmitItem
import com.zerofoundry.zeroconverter.bridge.NativeEngine
import com.zerofoundry.zeroconverter.bridge.NativeJobEventListener
import com.zerofoundry.zeroconverter.data.AppSettingsRepository
import com.zerofoundry.zeroconverter.data.ConversionRepository
import com.zerofoundry.zeroconverter.data.SafFileHelper
import com.zerofoundry.zeroconverter.data.SafeTrashManager
import com.zerofoundry.zeroconverter.video.VideoConversionCoordinator
import com.zerofoundry.zeroconverter.video.VideoConversionOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class ConversionForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val videoCoroutines = ConcurrentHashMap<String, Job>()
    private val pendingSourcesToTrash = ConcurrentHashMap<String, String>()
    private val inPlaceOutputs = ConcurrentHashMap<String, Boolean>()
    private val batchDispatchLock = Any()
    private lateinit var settings: AppSettingsRepository
    private val trashManager: SafeTrashManager
        get() = SafeTrashManager.forContext(applicationContext)
    private lateinit var notificationManager: NotificationManager

    @Volatile
    private var nativeListenerRegistered = false

    @Volatile
    private var totalQueued = 0

    @Volatile
    private var completedCount = 0

    @Volatile
    private var currentFileLabel = ""

    @Volatile
    private var currentPercent = -1

    @Volatile
    private var lastNotificationMs = 0L

    @Volatile
    private var lastCompletedOutputPath: String? = null

    @Volatile
    private var lastCompletedFormat: String = ""

    override fun onCreate() {
        super.onCreate()
        settings = AppSettingsRepository(applicationContext)
        notificationManager = getSystemService(NotificationManager::class.java)
        ensureChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Call startForeground immediately on Main thread with a lightweight notification
        // to satisfy Android 14/15 foreground service timing rules and never cause ANR.
        when (intent?.action) {
            ACTION_CANCEL_ALL -> {
                startTypedForeground(
                    buildProgressNotification(
                        title = getString(R.string.bg_cancelled),
                        text = getString(R.string.zc_status_cancelled),
                        percent = -1,
                    ),
                )
                videoCoroutines.values.forEach { it.cancel() }
                videoCoroutines.clear()
                ConversionRepository.markAllActiveCancelled(getString(R.string.zc_status_cancelled))
                scope.launch {
                    runCatching {
                        ensureNativeInitialized()
                        NativeEngine.cancelAllJobs()
                    }
                    postTerminalNotification(
                        getString(R.string.bg_cancelled),
                        getString(R.string.zc_status_cancelled),
                    )
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                return START_NOT_STICKY
            }

            ACTION_CANCEL_JOB -> {
                val jobId = intent.getStringExtra(EXTRA_JOB_ID)
                if (jobId != null) {
                    videoCoroutines.remove(jobId)?.cancel()
                    ConversionRepository.updateStatus(
                        id = jobId,
                        status = "Cancelled",
                        stage = "Cancelled",
                        message = getString(R.string.zc_status_cancelled),
                    )
                    scope.launch {
                        runCatching {
                            ensureNativeInitialized()
                            NativeEngine.cancelJob(jobId)
                        }
                        checkAllFinished()
                    }
                }
                return START_NOT_STICKY
            }

            ACTION_START_BATCH -> {
                startTypedForeground(
                    buildProgressNotification(
                        title = getString(R.string.zc_queue_starting),
                        text = getString(R.string.zc_queue_preparing),
                        percent = -1,
                    ),
                )
                val payloadJson = intent.getStringExtra(EXTRA_BATCH_JSON)
                if (payloadJson.isNullOrBlank()) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                scope.launch {
                    ensureNativeInitialized()
                    dispatchBatchJson(payloadJson)
                }
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    /**
     * Android 15 (API 35) invokes onTimeout() if a `mediaProcessing` foreground service
     * exceeds its runtime limit; cancel safely and release foreground state cleanly.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        videoCoroutines.values.forEach { it.cancel() }
        videoCoroutines.clear()
        ConversionRepository.markAllActiveCancelled(getString(R.string.zc_queue_conversionfailed))
        scope.launch {
            runCatching { NativeEngine.cancelAllJobs() }
        }
        postTerminalNotification(
            getString(R.string.zc_status_cancelled),
            getString(R.string.zc_queue_conversionfailed),
        )
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onDestroy() {
        runCatching { NativeEngine.setEventListener(null) }
        nativeListenerRegistered = false
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureNativeInitialized() {
        NativeEngine.init()
        if (!nativeListenerRegistered) {
            nativeListenerRegistered = true
            NativeEngine.setEventListener(object : NativeJobEventListener {
                // CRITICAL: Runs synchronously on Rust's JobManager thread while Mutex is held.
                // NEVER call back into NativeEngine JNI here — dispatch asynchronously onto IO.
                override fun onJobEvent(eventJson: String) {
                    scope.launch {
                        handleNativeEvent(eventJson)
                    }
                }
            })
        }
    }

    private fun startTypedForeground(notification: Notification) {
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM -> {
                startForeground(
                    NOTIFICATION_PROGRESS_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING,
                )
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                startForeground(
                    NOTIFICATION_PROGRESS_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            }
            else -> {
                startForeground(NOTIFICATION_PROGRESS_ID, notification)
            }
        }
    }

    private fun dispatchBatchJson(payloadJson: String) {
        val root = JSONObject(payloadJson)
        val arr = root.getJSONArray("items")
        val nativeItems = mutableListOf<ConversionSubmitItem>()
        val nativeClientIds = mutableListOf<String>()
        val livePrefs = settings.currentPreferences()
        val outputTreeUri = livePrefs.outputTreeUri
        val internalOutDir = SafFileHelper.defaultOutputDir(applicationContext).absolutePath

        totalQueued += arr.length()

        for (i in 0 until arr.length()) {
            val item = arr.getJSONObject(i)
            val clientJobId = item.optString("client_job_id", "job_${System.currentTimeMillis()}_$i")
            val inputPath = item.getString("input_path")
            val targetFormat = item.getString("output_format")
            val family = item.optString("family", "")
            val originalSourcePath = item.optString("original_real_path", "")
            val outputDirOverride = item.optString("output_dir_override", "").takeIf { it.isNotBlank() }
            val effectiveOutDir = outputDirOverride ?: internalOutDir
            val optsObj = item.optJSONObject("options") ?: JSONObject()
            val optsMap = mutableMapOf<String, Any?>()
            for (key in optsObj.keys()) {
                optsMap[key] = optsObj.get(key)
            }

            if (family == "video") {
                val srcFile = File(inputPath)
                val outFile = File(effectiveOutDir, "${srcFile.nameWithoutExtension}.$targetFormat")
                ConversionRepository.updateStatus(
                    id = clientJobId,
                    status = "Running",
                    stage = "Executing",
                    message = getString(R.string.zc_queue_starting),
                )

                val job = scope.launch {
                    val res = VideoConversionCoordinator.convert(
                        context = applicationContext,
                        inputFile = srcFile,
                        outputFile = outFile,
                        targetFormat = targetFormat,
                        options = VideoConversionOptions(
                            quality = optsObj.optInt("quality", 90),
                            preferFastTransmux = true,
                            preferMedia3 = settings.currentPreferences().preferMedia3Video,
                            bitrateKbps = optsObj.optInt("bitrate_kbps").takeIf { it > 0 },
                            trimStartMs = if (optsObj.has("trim_start_ms")) optsObj.optLong("trim_start_ms").takeIf { it > 0L } else null,
                            trimEndMs = if (optsObj.has("trim_end_ms")) optsObj.optLong("trim_end_ms").takeIf { it > 0L } else null,
                            targetSizeMb = if (optsObj.has("target_size_mb")) optsObj.optDouble("target_size_mb").takeIf { !it.isNaN() && it > 0.0 } else null,
                        ),
                        onProgress = { pct, msg ->
                            currentFileLabel = srcFile.name
                            currentPercent = pct.toInt()
                            ConversionRepository.updateProgress(clientJobId, "Executing", msg, pct)
                            maybeUpdateProgressNotification()
                        },
                    )
                    if (res.success && res.outputPath != null) {
                        val outF = File(res.outputPath)
                        val outVerified = outF.isFile && outF.length() > 0L
                        val outBytes = outF.length()
                        val publishedUri = if (outputDirOverride != null) {
                            null
                        } else {
                            SafFileHelper.publishOutput(applicationContext, outF, outputTreeUri)?.toString()
                        }
                        if (outVerified && originalSourcePath.isNotBlank()) {
                            trashManager.trashOriginalIfVerified(
                                outputFile = outF,
                                originalFile = File(originalSourcePath),
                                keepOriginal = false,
                            )
                        }
                        val finalOut = publishedUri ?: res.outputPath
                        lastCompletedOutputPath = finalOut
                        lastCompletedFormat = targetFormat
                        ConversionRepository.markCompleted(
                            id = clientJobId,
                            outputPathOrUri = finalOut,
                            message = res.message,
                            inputBytes = srcFile.length(),
                            outputBytes = outBytes,
                        )
                    } else {
                        ConversionRepository.markFailed(clientJobId, "Execute", res.message)
                    }
                    videoCoroutines.remove(clientJobId)
                    completedCount += 1
                    checkAllFinished()
                }
                videoCoroutines[clientJobId] = job
            } else {
                nativeClientIds.add(clientJobId)
                nativeItems.add(
                    ConversionSubmitItem(
                        inputPath = inputPath,
                        outputFolder = effectiveOutDir,
                        outputFormat = targetFormat,
                        options = optsMap,
                    ),
                )
                if (outputDirOverride != null) {
                    inPlaceOutputs[clientJobId] = true
                }
                if (originalSourcePath.isNotBlank()) {
                    pendingSourcesToTrash[clientJobId] = originalSourcePath
                }
            }
        }

        if (nativeItems.isNotEmpty()) {
            try {
                synchronized(batchDispatchLock) {
                    val realIds = NativeEngine.submitBatch(nativeItems)
                    val mapping = nativeClientIds.zip(realIds).toMap()
                    ConversionRepository.bindJobIds(mapping)
                    for ((clientId, realId) in mapping) {
                        pendingSourcesToTrash.remove(clientId)?.let { orig ->
                            pendingSourcesToTrash[realId] = orig
                        }
                        inPlaceOutputs.remove(clientId)?.let { flag ->
                            inPlaceOutputs[realId] = flag
                        }
                    }
                }
            } catch (e: Exception) {
                val errMsg = e.message ?: getString(R.string.zc_queue_conversionfailed)
                for (cid in nativeClientIds) {
                    pendingSourcesToTrash.remove(cid)
                    inPlaceOutputs.remove(cid)
                    ConversionRepository.markFailed(cid, "Validate", errMsg)
                }
                postTerminalNotification(getString(R.string.zc_error_title), errMsg)
                checkAllFinished()
            }
        }
    }

    private fun handleNativeEvent(eventJson: String) {
        synchronized(batchDispatchLock) {
            val root = runCatching { JSONObject(eventJson) }.getOrNull() ?: return
            val type = root.optString("type")
            val payload = root.optJSONObject("payload") ?: return

        when (type) {
            "JobStarted" -> {
                val id = payload.optString("id")
                ConversionRepository.updateStatus(
                    id = id,
                    status = "Running",
                    stage = "Executing",
                    message = getString(R.string.zc_queue_converting),
                )
                ConversionRepository.findJob(id)?.let { currentFileLabel = it.fileName }
                maybeUpdateProgressNotification(force = true)
            }

            "JobStatusChanged" -> {
                val id = payload.optString("id")
                val status = payload.optString("status")
                if (status == "Cancelled") {
                    ConversionRepository.updateStatus(
                        id = id,
                        status = "Cancelled",
                        stage = "Cancelled",
                        message = getString(R.string.zc_status_cancelled),
                    )
                    completedCount += 1
                    checkAllFinished()
                }
            }

            "JobProgressUpdated" -> {
                val id = payload.optString("id")
                val prog = payload.optJSONObject("progress") ?: return
                val stage = prog.optString("stage", "Executing")
                val msg = prog.optString("message", "")
                val pct = if (prog.isNull("percent")) null else prog.optDouble("percent").toFloat()
                ConversionRepository.updateProgress(id, stage, msg, pct)
                ConversionRepository.findJob(id)?.let { currentFileLabel = it.fileName }
                currentPercent = pct?.toInt() ?: -1
                maybeUpdateProgressNotification()
            }

            "JobCompleted" -> {
                val id = payload.optString("id")
                val result = payload.optJSONObject("result")
                val success = result?.optBoolean("success", false) ?: false
                val outPath = result?.optString("output_path")?.takeIf { !result.isNull("output_path") }
                val message = result?.optString("message").orEmpty()
                val inBytes = result?.optJSONObject("input_integrity")?.optLong("byte_size")
                val outBytes = result?.optJSONObject("output_integrity")?.optLong("byte_size")

                if (success && outPath != null) {
                    val outFile = File(outPath)
                    val outVerified = outFile.isFile && outFile.length() > 0L
                    val isInPlace = inPlaceOutputs.remove(id) == true
                    val published = if (isInPlace) {
                        null
                    } else {
                        SafFileHelper.publishOutput(
                            applicationContext,
                            outFile,
                            settings.currentPreferences().outputTreeUri,
                        )
                    }
                    val originalReal = pendingSourcesToTrash.remove(id)
                    if (outVerified && originalReal != null) {
                        trashManager.trashOriginalIfVerified(
                            outputFile = outFile,
                            originalFile = File(originalReal),
                            keepOriginal = false,
                        )
                    }
                    val finalOut = published?.toString() ?: outPath
                    lastCompletedOutputPath = finalOut
                    lastCompletedFormat = ConversionRepository.findJob(id)?.outputFormat
                        ?: outPath.substringAfterLast('.', "")
                    ConversionRepository.markCompleted(
                        id = id,
                        outputPathOrUri = finalOut,
                        message = message.ifBlank { getString(R.string.zc_status_done) },
                        inputBytes = inBytes,
                        outputBytes = outBytes,
                    )
                } else {
                    inPlaceOutputs.remove(id)
                    pendingSourcesToTrash.remove(id)
                    ConversionRepository.markFailed(
                        id = id,
                        stage = "Execute",
                        message = message.ifBlank { getString(R.string.zc_queue_conversionfailed) },
                    )
                }
                completedCount += 1
                maybeUpdateProgressNotification(force = true)
                checkAllFinished()
            }

            "JobFailed" -> {
                val id = payload.optString("id")
                val failure = payload.optJSONObject("failure")
                val stage = failure?.optString("stage", "Execute") ?: "Execute"
                val msg = failure?.optString("message", getString(R.string.zc_queue_conversionfailed))
                    ?: getString(R.string.zc_queue_conversionfailed)
                pendingSourcesToTrash.remove(id)
                inPlaceOutputs.remove(id)
                ConversionRepository.markFailed(id, stage, msg)
                completedCount += 1
                maybeUpdateProgressNotification(force = true)
                checkAllFinished()
            }
        }
        }
    }

    private fun maybeUpdateProgressNotification(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastNotificationMs < 200L) return
        lastNotificationMs = now
        val title = getString(
            R.string.bg_converting_title,
            completedCount.coerceAtMost(totalQueued.coerceAtLeast(1)),
            totalQueued.coerceAtLeast(1),
        )
        val text = currentFileLabel.ifBlank { getString(R.string.zc_queue_converting) }
        notificationManager.notify(
            NOTIFICATION_PROGRESS_ID,
            buildProgressNotification(title, text, currentPercent),
        )
    }

    private fun checkAllFinished() {
        val activeRepoJobs = ConversionRepository.hasActiveJobs()
        val videoActive = videoCoroutines.values.any { it.isActive }
        if (!activeRepoJobs && !videoActive) {
            totalQueued = 0
            completedCount = 0
            val shareTarget = lastCompletedOutputPath
            val shareFmt = lastCompletedFormat
            lastCompletedOutputPath = null
            lastCompletedFormat = ""
            postTerminalNotification(
                title = getString(R.string.bg_done_title),
                body = getString(R.string.bg_done_body),
                shareOutputPathOrUri = shareTarget,
                shareFormat = shareFmt,
            )
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun buildProgressNotification(title: String, text: String, percent: Int): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                action = MainActivity.ACTION_OPEN_QUEUE
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancelIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ConversionForegroundService::class.java).apply {
                action = ACTION_CANCEL_ALL
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .setProgress(100, percent.coerceIn(0, 100), percent < 0)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.zc_common_cancel),
                cancelIntent,
            )
            .build()
    }

    private fun postTerminalNotification(
        title: String,
        body: String,
        shareOutputPathOrUri: String? = null,
        shareFormat: String = "",
    ) {
        val openIntent = PendingIntent.getActivity(
            this,
            2,
            Intent(this, MainActivity::class.java).apply {
                action = MainActivity.ACTION_OPEN_QUEUE
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setContentIntent(openIntent)

        if (!shareOutputPathOrUri.isNullOrBlank()) {
            runCatching {
                SafFileHelper.shareFileIntent(applicationContext, shareOutputPathOrUri, shareFormat)
            }.getOrNull()?.let { shareIntent ->
                val sharePending = PendingIntent.getActivity(
                    this,
                    3,
                    shareIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                builder.addAction(
                    android.R.drawable.ic_menu_share,
                    getString(R.string.notif_action_share),
                    sharePending,
                )
            }
        }
        notificationManager.notify(NOTIFICATION_DONE_ID, builder.build())
    }

    private fun ensureChannels() {
        val channel = NotificationChannel(
            CHANNEL_PROGRESS,
            getString(R.string.bg_service_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.bg_service_channel_desc)
        }
        notificationManager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_PROGRESS = "zc_conversion_progress"
        const val NOTIFICATION_PROGRESS_ID = 1001
        const val NOTIFICATION_DONE_ID = 1002

        const val ACTION_START_BATCH = "com.zerofoundry.zeroconverter.action.START_BATCH"
        const val ACTION_CANCEL_ALL = "com.zerofoundry.zeroconverter.action.CANCEL_ALL"
        const val ACTION_CANCEL_JOB = "com.zerofoundry.zeroconverter.action.CANCEL_JOB"
        const val EXTRA_BATCH_JSON = "extra_batch_json"
        const val EXTRA_JOB_ID = "extra_job_id"

        fun startBatch(context: Context, batchJson: String) {
            val intent = Intent(context, ConversionForegroundService::class.java).apply {
                action = ACTION_START_BATCH
                putExtra(EXTRA_BATCH_JSON, batchJson)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun cancelJob(context: Context, jobId: String) {
            context.startService(
                Intent(context, ConversionForegroundService::class.java).apply {
                    action = ACTION_CANCEL_JOB
                    putExtra(EXTRA_JOB_ID, jobId)
                },
            )
        }

        fun cancelAll(context: Context) {
            context.startService(
                Intent(context, ConversionForegroundService::class.java).apply {
                    action = ACTION_CANCEL_ALL
                },
            )
        }
    }
}
