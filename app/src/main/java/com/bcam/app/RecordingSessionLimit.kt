package com.bcam.app

/** Wall-clock independent limit for one session, including pauses and camera restarts. */
internal class RecordingSessionLimit(private val startElapsedMs: Long, private val limitMinutes: Int,
                                     private val useNative: Boolean = true) {
    /** Null is Unlimited; zero means the session must stop. Saturate impossible clock extremes. */
    fun remainingMs(nowElapsedMs: Long): Long? {
        if (limitMinutes <= 0) return null
        if (useNative && NativeApp.AVAILABLE) try {
            val result = NativeApp.recordRemaining(startElapsedMs, limitMinutes, nowElapsedMs)
            if (result >= 0) return result
        } catch (_: LinkageError) {}
        val duration = limitMinutes * 60_000L
        val deadline = if (startElapsedMs > Long.MAX_VALUE-duration) Long.MAX_VALUE else startElapsedMs+duration
        return if (nowElapsedMs >= deadline) 0L else if (nowElapsedMs < 0 && deadline > Long.MAX_VALUE+nowElapsedMs) Long.MAX_VALUE
            else deadline-nowElapsedMs
    }
}
