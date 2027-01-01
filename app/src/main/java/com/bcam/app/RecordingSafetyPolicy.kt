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
        maxOf(BASE_FREE_BYTES, safeProduct(bitsPerSecond.coerceAtLeast(0L) / 8, RESERVE_SECONDS))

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
    fun remainingMs(freeBytes: Long, bitsPerSecond: Long, native: Boolean = true): Long {
        if (native && NativeApp.AVAILABLE) try { return NativeApp.recordStorage(freeBytes, bitsPerSecond) } catch (_: LinkageError) {}
        if (bitsPerSecond <= 0L) return 0L
        val reserve = minimumFreeBytes(bitsPerSecond)
        val usable = if (freeBytes <= reserve) 0L else freeBytes - reserve
        return safeProduct(usable / (bitsPerSecond / 8).coerceAtLeast(1L), 1000L)
    }
    private fun safeProduct(a: Long, b: Long): Long =
        if (a > Long.MAX_VALUE / b) Long.MAX_VALUE else a * b

    data class Plan(val stopReason: String?, val quality: AutoQualityPolicy.Level, val nativeUsed: Boolean = false)
    /** A single transition for both resource safety and quality policy. */
    fun plan(free: Long, bits: Long, battery: Int?, plugged: Boolean, heat: Int,
             native: Boolean = true): Plan {
        if (native && NativeApp.AVAILABLE) {
            val code = try { NativeApp.recordPlan(free,bits,battery ?: 0,battery != null,plugged,heat) }
                catch (_: LinkageError) { -1 }
            if (code in 0..11) return Plan(when(code and 3) {
                1 -> "storage is almost full"
                2 -> "the battery is almost empty"
                3 -> "the phone is too hot"
                else -> null
            }, AutoQualityPolicy.Level.entries[code shr 2], nativeUsed = true)
        }
        return Plan(stopReason(free,bits,battery,plugged,heat),
            AutoQualityPolicy.level(heat,battery,plugged,remainingMs(free,bits,native=false)))
    }

    fun segmentBytes(bits: Long, minutes: Int, native: Boolean = true): Long {
        if (native && NativeApp.AVAILABLE) try { return NativeApp.recordSegment(bits,minutes) } catch (_: LinkageError) {}
        return try { Math.multiplyExact(Math.multiplyExact(bits / 8, minutes.toLong()), 60L).coerceIn(50_000_000L,3_900_000_000L) }
        catch (_: ArithmeticException) { if ((bits < 0) == (minutes < 0)) 3_900_000_000L else 50_000_000L }
    }
}
