package com.bcam.app

/** Pure policy shared by notifications, overlay, and the recorder worker. */
internal object RecordingPausePolicy {
    /** Allow MediaRecorder's first frames to settle before trying to pause. */
    const val WARMUP_MS = 750L

    /** Resume cancels a pending pause as well as resuming a paused recorder. */
    fun showsResume(paused: Boolean, pendingPause: Boolean): Boolean = paused || pendingPause

    fun pauseDelayMs(recorderStartedAtMs: Long, nowMs: Long): Long =
        (WARMUP_MS - (nowMs - recorderStartedAtMs)).coerceAtLeast(0L)

    /**
     * The recorder can end underneath a pause: another app takes the camera, the
     * recorder fails, or the camera is switched. The user asked for no recording,
     * so stay paused and wait for Resume instead of filming again on the retry.
     */
    fun staysPausedAfterInterruption(paused: Boolean, sessionEnding: Boolean): Boolean =
        paused && !sessionEnding
}
