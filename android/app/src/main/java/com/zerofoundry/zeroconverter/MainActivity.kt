package com.zerofoundry.zeroconverter

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.zerofoundry.zeroconverter.data.AppSettingsRepository
import com.zerofoundry.zeroconverter.data.SafFileHelper
import com.zerofoundry.zeroconverter.service.FolderWatchService
import com.zerofoundry.zeroconverter.ui.MainViewModel
import com.zerofoundry.zeroconverter.ui.ZeroConverterRootScreen
import com.zerofoundry.zeroconverter.ui.theme.ZeroConverterTheme

class MainActivity : AppCompatActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var initialTab by mutableIntStateOf(0)

    private val pickFilesLauncher =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) {
                viewModel.addUris(uris)
            }
        }

    private val pickFolderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                viewModel.addFolderTree(uri)
            }
        }

    private val pickOutputFolderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                runCatching {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                }
                viewModel.settingsRepo.setOutputTreeUri(uri.toString())
            }
        }

    private val pickWatchFolderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                val realPath = SafFileHelper.resolveRealPathFromTreeUri(uri)
                if (realPath != null) {
                    viewModel.addExtraWatchFolder(realPath)
                }
            }
        }

    private val requestNotificationsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
            viewModel.refreshPermissions()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ensureNotificationPermission()
        handleIntent(intent)

        setContent {
            ZeroConverterTheme {
                ZeroConverterRootScreen(
                    viewModel = viewModel,
                    initialTab = initialTab,
                    onPickFiles = { pickFilesLauncher.launch(arrayOf("*/*")) },
                    onPickFolder = { pickFolderLauncher.launch(null) },
                    onPickOutputFolder = { pickOutputFolderLauncher.launch(null) },
                    onPickWatchFolder = { pickWatchFolderLauncher.launch(null) },
                    onRequestNotifications = { requestNotificationPermissionOrSettings() },
                    onRequestAllFilesAccess = { openAllFilesAccessSettings() },
                    onRequestBatteryExemption = { openBatteryOptimizationExemption() },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissions()
        viewModel.refreshTrash()
        if (viewModel.preferences.value.folderWatchEnabled &&
            AppSettingsRepository.hasAllFilesAccess() &&
            !FolderWatchService.isRunning.value
        ) {
            runCatching { FolderWatchService.start(this) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun openAllFilesAccessSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName"),
            )
            runCatching { startActivity(intent) }.onFailure {
                runCatching {
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }
            }
        }
    }

    private fun openBatteryOptimizationExemption() {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName"),
        )
        runCatching { startActivity(intent) }.onFailure {
            runCatching {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (uri != null) {
                    viewModel.addUris(listOf(uri))
                    initialTab = 0
                }
            }

            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                val uris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                if (!uris.isNullOrEmpty()) {
                    viewModel.addUris(uris)
                    initialTab = 0
                }
            }

            ACTION_OPEN_QUEUE -> initialTab = 1
            ACTION_OPEN_SETTINGS_ABOUT -> initialTab = 2
            ACTION_QUICK_OPTIONS -> {
                val path = intent.getStringExtra(EXTRA_QUICK_PATH)
                val target = intent.getStringExtra(EXTRA_QUICK_TARGET)
                val maxSize = if (intent.hasExtra(EXTRA_QUICK_MAX_SIZE)) {
                    intent.getIntExtra(EXTRA_QUICK_MAX_SIZE, 0).takeIf { it > 0 }
                } else {
                    null
                }
                if (!path.isNullOrBlank() && !target.isNullOrBlank()) {
                    viewModel.showQuickPrompt(path, target, maxSize)
                }
            }
        }
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                requestNotificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun requestNotificationPermissionOrSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = AppSettingsRepository.hasNotificationPermission(this)
            if (!granted && shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                requestNotificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
            if (!granted) {
                runCatching {
                    val settingsIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                    }
                    startActivity(settingsIntent)
                }.onFailure {
                    requestNotificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }

    companion object {
        const val ACTION_OPEN_QUEUE = "com.zerofoundry.zeroconverter.OPEN_QUEUE"
        const val ACTION_OPEN_SETTINGS_ABOUT = "com.zerofoundry.zeroconverter.OPEN_SETTINGS_ABOUT"
        const val ACTION_QUICK_OPTIONS = "com.zerofoundry.zeroconverter.QUICK_OPTIONS"
        const val EXTRA_QUICK_PATH = "extra_quick_path"
        const val EXTRA_QUICK_TARGET = "extra_quick_target"
        const val EXTRA_QUICK_MAX_SIZE = "extra_quick_max_size"
    }
}
