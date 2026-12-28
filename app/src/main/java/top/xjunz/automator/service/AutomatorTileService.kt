package top.xjunz.automator.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import top.xjunz.automator.R
import top.xjunz.automator.app.AutomatorViewModel
import top.xjunz.automator.main.MainActivity

/**
 * Quick Settings Tile for one-tap start/stop of AutoSkip from the notification shade.
 */
@RequiresApi(Build.VERSION_CODES.N)
class AutomatorTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileState()
    }

    override fun onClick() {
        super.onClick()
        val vm = AutomatorViewModel.get()
        if (!vm.initialized) vm.init()
        val shizukuReady = vm.isAvailable.value == true && vm.isGranted.value == true
        if (shizukuReady) {
            vm.toggleService()
            syncTileState()
        } else {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = android.app.PendingIntent.getActivity(
                    this, 0, intent,
                    android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }
    }

    private fun syncTileState() {
        val tile = qsTile ?: return
        val vm = AutomatorViewModel.get()
        val running = vm.isAnyBackendRunning()
        tile.label = getString(R.string.app_name)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                vm.isRunning.value == true -> getString(R.string.tile_shizuku_running)
                FallbackAccessibilityService.instance != null -> getString(R.string.tile_accessibility_running)
                else -> getString(R.string.tile_stopped)
            }
        }
        tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    companion object {
        fun requestTileUpdate(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                runCatching {
                    requestListeningState(context, ComponentName(context, AutomatorTileService::class.java))
                }
            }
        }
    }
}
