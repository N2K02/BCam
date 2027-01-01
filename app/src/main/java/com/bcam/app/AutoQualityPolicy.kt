package com.bcam.app

/**
 * Keeps a recording going when the phone gets hot or runs low, by asking less of it. It only ever
 * lowers the chosen settings, and only for the rest of the current recording.
 */
internal object AutoQualityPolicy {
    enum class Level { CHOSEN, LIGHTER, LIGHTEST }

    private const val THERMAL_SEVERE = 3
    private const val THERMAL_CRITICAL = 4
    private const val LOW_BATTERY = 15
    /** Less recording time than this left on the phone calls for smaller files. */
    private const val SHORT_SPACE_MS = 10 * 60_000L

    fun level(thermalStatus: Int, batteryPercent: Int?, plugged: Boolean, spaceLeftMs: Long): Level = when {
        thermalStatus >= THERMAL_CRITICAL -> Level.LIGHTEST
        thermalStatus >= THERMAL_SEVERE -> Level.LIGHTER
        batteryPercent != null && !plugged && batteryPercent <= LOW_BATTERY -> Level.LIGHTER
        spaceLeftMs < SHORT_SPACE_MS -> Level.LIGHTER
        else -> Level.CHOSEN
    }

    fun apply(chosen: VideoSettings, level: Level, native: Boolean = true): VideoSettings {
        if (level == Level.CHOSEN) return chosen
        if (native && NativeApp.AVAILABLE) {
            val packed = try { NativeApp.recordQuality(chosen.resolution,chosen.fps,chosen.quality,level.ordinal) } catch (_: LinkageError) { -1L }
            if (packed >= 0) return chosen.copy(resolution=(packed ushr 32).toInt(),fps=((packed ushr 16) and 0xffff).toInt(),quality=(packed and 0xffff).toInt())
        }
        return when (level) {
        Level.CHOSEN -> chosen
        Level.LIGHTER -> chosen.copy(resolution = minOf(chosen.resolution, 1080), fps = minOf(chosen.fps, 30), quality = 0)
        Level.LIGHTEST -> chosen.copy(resolution = 720, fps = minOf(chosen.fps, 24), quality = 0)
        }
    }

    /** The settings to go on with, or null when nothing changes. Never back up in the same recording: that would make it jump. */
    fun next(chosen: VideoSettings, current: Level, wanted: Level): VideoSettings? {
        if (wanted <= current) return null
        return apply(chosen, wanted).takeIf { it != apply(chosen, current) }
    }
}
