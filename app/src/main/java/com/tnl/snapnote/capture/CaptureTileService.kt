package com.tnl.snapnote.capture

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.tnl.snapnote.ui.MainActivity

/** Ô "TNL chụp" trong Quick Settings: chụp mà không cần nút nổi. */
class CaptureTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.let {
            it.state = if (CaptureService.instance != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            it.subtitleCompat(if (CaptureService.instance != null) "Bấm để chụp" else "Chưa có phiên")
            it.updateTile()
        }
    }

    private fun Tile.subtitleCompat(s: String) {
        if (Build.VERSION.SDK_INT >= 29) subtitle = s
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        val target = if (CaptureService.instance != null) TileTriggerActivity::class.java else MainActivity::class.java
        val intent = Intent(this, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            val pi = PendingIntent.getActivity(this, 7, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
