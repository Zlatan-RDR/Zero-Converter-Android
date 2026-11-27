package com.zerofoundry.zeroconverter.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.zerofoundry.zeroconverter.MainActivity
import com.zerofoundry.zeroconverter.R
import com.zerofoundry.zeroconverter.data.AppSettingsRepository

/**
 * Android Quick Settings tile allowing one-tap toggling of [FolderWatchService]
 * directly from the system status bar shade.
 */
@RequiresApi(Build.VERSION_CODES.N)
class RenameWatchTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileUi()
    }

    override fun onClick() {
        super.onClick()
        val settings = AppSettingsRepository(applicationContext)
        val currentlyRunning = FolderWatchService.isRunning.value

        if (currentlyRunning) {
            settings.setFolderWatch(false)
            FolderWatchService.stop(applicationContext)
            syncTileUi(forceRunning = false)
            return
        }

        if (!AppSettingsRepository.hasAllFilesAccess()) {
            val openAppIntent = Intent(applicationContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            openActivitySafely(openAppIntent)
            syncTileUi(forceRunning = false, needsPermission = true)
            return
        }

        settings.setFolderWatch(true)
        FolderWatchService.start(applicationContext)
        syncTileUi(forceRunning = true)
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openActivitySafely(intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                applicationContext,
                4001,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun syncTileUi(
        forceRunning: Boolean? = null,
        needsPermission: Boolean = false,
    ) {
        val tile = qsTile ?: return
        val prefs = AppSettingsRepository(applicationContext).currentPreferences()
        val running = forceRunning ?: FolderWatchService.isRunning.value
        val dirCount = FolderWatchService.observedDirCount.value
            .takeIf { it > 0 } ?: prefs.effectiveWatchFolders().size

        tile.label = getString(R.string.tile_watch_label)
        tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                needsPermission -> getString(R.string.tile_watch_needs_perm)
                running -> getString(R.string.tile_watch_active_sub, dirCount)
                else -> getString(R.string.tile_watch_paused_sub)
            }
        }
        tile.updateTile()
    }

    companion object {
        fun requestSync(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                runCatching {
                    requestListeningState(
                        context,
                        ComponentName(context, RenameWatchTileService::class.java),
                    )
                }
            }
        }
    }
}
