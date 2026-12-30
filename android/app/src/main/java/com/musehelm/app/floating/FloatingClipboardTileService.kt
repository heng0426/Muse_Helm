package com.musehelm.app.floating

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.musehelm.app.MainActivity
import com.musehelm.app.MuseHelmApp

/**
 * Independent Quick Settings Tile ("悬浮剪贴板") that toggles Floating Clipboard Mode
 * without affecting the existing one-shot "传剪贴板" tile.
 */
class FloatingClipboardTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val app = runCatching { MuseHelmApp.instance }.getOrNull() ?: return
        val controller = app.floatingClipboard
        if (controller.isModeActive.value) {
            controller.exitMode()
            refreshTile()
            return
        }

        when (controller.enterMode()) {
            EnterFloatingResult.ENTERED,
            EnterFloatingResult.ALREADY_ACTIVE,
            -> refreshTile()

            EnterFloatingResult.NOT_PAIRED,
            EnterFloatingResult.NEEDS_OVERLAY_PERMISSION,
            -> {
                val intent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(MainActivity.EXTRA_ENTER_FLOATING_CLIPBOARD, true)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val pi = PendingIntent.getActivity(
                        this,
                        28916,
                        intent,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )
                    startActivityAndCollapse(pi)
                } else {
                    @Suppress("DEPRECATION")
                    startActivityAndCollapse(intent)
                }
            }
        }
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val active = runCatching { MuseHelmApp.instance.floatingClipboard.isModeActive.value }
            .getOrDefault(false)
        tile.label = "悬浮剪贴板"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (active) "运行中" else "点按开启"
        }
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    companion object {
        fun requestRefresh(context: Context) {
            runCatching {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, FloatingClipboardTileService::class.java),
                )
            }
        }
    }
}
