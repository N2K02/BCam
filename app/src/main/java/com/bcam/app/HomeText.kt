package com.bcam.app

import java.util.Locale

/** Pure wording for Home, kept away from Compose so it can be tested. */
internal object HomeText {
    fun title(phase: RecordingStatus.Phase): String = when (phase) {
        RecordingStatus.Phase.IDLE -> "Ready to record"
        RecordingStatus.Phase.PREPARING -> "Starting the camera"
        RecordingStatus.Phase.RECORDING -> "Recording"
        RecordingStatus.Phase.PAUSED -> "Paused"
        RecordingStatus.Phase.SAVING -> "Saving your video"
    }

    fun clock(ms: Long): String {
        val seconds = ms.coerceAtLeast(0L) / 1000
        val h = seconds / 3600
        val m = seconds / 60 % 60
        val s = seconds % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%d:%02d", m, s)
    }

    fun space(remainingMs: Long): String {
        val minutes = remainingMs / 60_000
        return when {
            minutes < 1 -> "No space left to record"
            minutes < 60 -> "Space for about $minutes min"
            minutes < 48 * 60 -> "Space for about ${minutes / 60} h" +
                (if (minutes % 60 >= 1 && minutes < 10 * 60) " ${minutes % 60} min" else "")
            else -> "Space for more than ${minutes / (24 * 60)} days"
        }
    }

    fun setup(settings: VideoSettings, frontCamera: Boolean): String = listOf(
        if (frontCamera) "Front camera" else "Back camera",
        VideoSettings.resolutionLabel(settings.resolution),
        "${settings.fps} fps",
        if (settings.audio) "sound on" else "no sound",
        if (settings.autoStopMinutes == 0) "no time limit" else "stops after ${settings.autoStopMinutes} min",
    ).joinToString(" · ")
}
