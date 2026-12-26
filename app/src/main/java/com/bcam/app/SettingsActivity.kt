package com.bcam.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Material 3 settings and updates, shared with UpdatesActivity. */
class SettingsActivity : ComponentActivity() {
    companion object {
        const val EXTRA_CHECK_UPDATES = "check_updates"
        /** Shows Home, with the videos and controls, without stopping a recording. */
        const val ACTION_OPEN_HOME = "com.bcam.app.OPEN_HOME"
    }
    private var requestedPage by mutableStateOf(BCamPage.SETTINGS)
    /** Counts requests that reach an already open screen. */
    private var newRequests by mutableStateOf(0)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) openRequestedPage()
        BCamSharedUpdater.initialize(this)
        setContent { BCamMaterialScreen(this, startPage = requestedPage, newRequests = newRequests,
            checkNow = requestedPage == BCamPage.UPDATES) }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openRequestedPage()
        newRequests++
    }

    private fun openRequestedPage() {
        requestedPage = startPage(
            openHome = intent?.action == ACTION_OPEN_HOME,
            checkUpdates = intent?.getBooleanExtra(EXTRA_CHECK_UPDATES, false) == true)
        if (requestedPage.stopsRecording) stopRecordingOnEntry()
    }

    private fun stopRecordingOnEntry() {
        stopActionWhenOpeningSettings(RecordService.isRunning)?.let { action ->
            startService(Intent(this, RecordService::class.java).setAction(action))
        }
    }

    override fun onResume() {
        super.onResume()
        BCamSharedUpdater.controller.onHostResume(this, BCamSharedUpdater.guard)
    }
}
