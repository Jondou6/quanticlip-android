package com.quantisheet.quanticast.core

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.quantisheet.quanticast.MainActivity
import com.quantisheet.quanticast.R

/** Start or stop a recording from Quick Settings, like Control Center on iPhone. */
class RecordTile : TileService() {
    override fun onStartListening() {
        val t = qsTile ?: return
        val on = Live.state.value is Live.State.Recording
        t.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = if (on) "Stop recording" else "Record screen"
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = "QuantiClip"
        t.icon = Icon.createWithResource(this, R.drawable.ic_stat_record)
        t.updateTile()
    }

    override fun onClick() {
        if (Live.state.value is Live.State.Recording) { RecordService.stop(this); return }
        val i = Intent(this, MainActivity::class.java).setAction(MainActivity.RECORD).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE))
        else @Suppress("DEPRECATION") startActivityAndCollapse(i)
    }
}
