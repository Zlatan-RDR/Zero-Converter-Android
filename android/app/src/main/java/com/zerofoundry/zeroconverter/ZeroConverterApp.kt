package com.zerofoundry.zeroconverter

import android.app.Application
import com.zerofoundry.zeroconverter.bridge.NativeEngine
import com.zerofoundry.zeroconverter.data.AppSettingsRepository
import com.zerofoundry.zeroconverter.service.FolderWatchService
import com.zerofoundry.zeroconverter.update.UpdateChecker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ZeroConverterApp : Application() {
    lateinit var settings: AppSettingsRepository
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        installCrashLogger()
        super.onCreate()
        settings = AppSettingsRepository(this)
        settings.applySavedLocale()
        // Pre-warm native Rust engine off the Main Thread
        appScope.launch {
            runCatching { NativeEngine.init() }
        }
        UpdateChecker.schedulePeriodic(this, settings.state.value.autoUpdateCheck)
        if (settings.state.value.folderWatchEnabled && AppSettingsRepository.hasAllFilesAccess()) {
            runCatching { FolderWatchService.start(this) }
        }
    }

    private fun installCrashLogger() {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val baseDir = getExternalFilesDir(null) ?: filesDir
                baseDir.mkdirs()
                val logFile = File(baseDir, "crash.log")
                val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
                val trace = buildString {
                    appendLine("=== ZeroConverter Crash [$stamp] ===")
                    appendLine("Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                    appendLine("Thread: ${thread.name}")
                    appendLine(throwable.stackTraceToString())
                    appendLine()
                }
                logFile.appendText(trace)
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }
}
