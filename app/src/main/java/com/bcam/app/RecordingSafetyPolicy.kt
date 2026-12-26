package com.bcam.app

/** Pure limits that let a recording end cleanly before the phone runs out of something. */
internal object RecordingSafetyPolicy {
    /** How often the recorder checks storage, battery and temperature. */
    const val CHECK_MS = 30_000L
    private const val BASE_FREE_BYTES = 300_000_000L
    /** Three checks' worth of video, so high bitrates can't fill the disk between two checks. */
    private const val RESERVE_SECONDS = 3 * CHECK_MS / 1000
    private const val MIN_BATTERY_PERCENT = 5
    /** PowerManager.THERMAL_STATUS_EMERGENCY: Android is about to switch parts of the phone off. */
    const val THERMAL_EMERGENCY = 5

    fun minimumFreeBytes(bitsPerSecond: Long): Long =
        maxOf(BASE_FREE_BYTES, bitsPerSecond.coerceAtLeast(0L) / 8 * RESERVE_SECONDS)

    /** Why recording must stop now, or null when it can go on. */
    fun stopReason(
        freeBytes: Long,
        bitsPerSecond: Long,
        batteryPercent: Int?,
        plugged: Boolean,
        thermalStatus: Int,
    ): String? = when {
        freeBytes < minimumFreeBytes(bitsPerSecond) -> "storage is almost full"
        batteryPercent != null && !plugged && batteryPercent <= MIN_BATTERY_PERCENT ->
            "the battery is almost empty"
        thermalStatus >= THERMAL_EMERGENCY -> "the phone is too hot"
        else -> null
    }

    /** Recording time that fits in [freeBytes] before the storage stop. */
    fun remainingMs(freeBytes: Long, bitsPerSecond: Long): Long {
        if (bitsPerSecond <= 0L) return 0L
        val usable = (freeBytes - minimumFreeBytes(bitsPerSecond)).coerceAtLeast(0L)
        return usable / (bitsPerSecond / 8).coerceAtLeast(1L) * 1000L
    }
}
