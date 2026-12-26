package com.bcam.app

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings tile: start recording, or stop and save it. */
class RecordingTileService : TileService() {
    companion object {
        /** Ask Android to redraw the tile after the recorder changed state. */
        fun refresh(context: Context) {
            runCatching {
                requestListeningState(context, ComponentName(context, RecordingTileService::class.java))
            }
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        render()
    }

    override fun onClick() {
        super.onClick()
        if (RecordService.isRunning) {
            startService(Intent(this, RecordService::class.java).setAction(RecordService.ACTION_STOP))
        } else if (isLocked) {
            unlockAndRun { openRecorder() }
        } else {
            openRecorder()
        }
    }

    /** The recorder must start from a visible activity, which also handles missing permissions. */
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openRecorder() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(
                this, 7, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun render() {
        val phase = RecordingStatus.state.value.phase
        qsTile?.apply {
            state = if (RecordService.isRunning) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = "BCam"
            if (Build.VERSION.SDK_INT >= 29) subtitle = when (phase) {
                RecordingStatus.Phase.IDLE -> "Tap to record"
                else -> HomeText.title(phase)
            }
            updateTile()
        }
    }
}
