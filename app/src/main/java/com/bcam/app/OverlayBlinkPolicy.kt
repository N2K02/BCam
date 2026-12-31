package com.bcam.app

/** The visible status dot need not wake the camera's process when the display is dark. */
internal object OverlayBlinkPolicy {
    const val INTERVAL_MS = 650L

    fun shouldBlink(interactive: Boolean, recording: Boolean, overlayAttached: Boolean): Boolean =
        interactive && recording && overlayAttached
}
