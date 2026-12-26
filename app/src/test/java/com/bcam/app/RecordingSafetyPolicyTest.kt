package com.bcam.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingSafetyPolicyTest {
    private val fullHd = VideoSettings().expectedBitsPerSecond()
    private fun reason(free: Long = 50_000_000_000L, bits: Long = fullHd, battery: Int? = 80,
                       plugged: Boolean = false, heat: Int = 0) =
        RecordingSafetyPolicy.stopReason(free, bits, battery, plugged, heat)

    @Test fun healthyPhoneKeepsRecording() {
        assertNull(reason())
        assertNull(reason(battery = null))
        assertNull(reason(battery = 3, plugged = true))
        assertNull(reason(heat = 4))
    }

    @Test fun stopsForStorageBatteryAndHeat() {
        assertEquals("storage is almost full", reason(free = 299_999_999L))
        assertEquals("the battery is almost empty", reason(battery = 5))
        assertEquals("the phone is too hot", reason(heat = 5))
    }

    @Test fun reserveCoversEverythingWrittenBetweenTwoChecks() {
        val bits = VideoSettings.MAX_BITRATE.toLong()
        val writtenBetweenChecks = bits / 8 * RecordingSafetyPolicy.CHECK_MS / 1000
        assertTrue(RecordingSafetyPolicy.minimumFreeBytes(bits) > 2 * writtenBetweenChecks)
        assertEquals(300_000_000L, RecordingSafetyPolicy.minimumFreeBytes(0L))
        assertEquals(300_000_000L, RecordingSafetyPolicy.minimumFreeBytes(fullHd))
    }

    @Test fun remainingTimeLeavesTheReserveUntouched() {
        val bits = 8_000_000L // 1 MB a second
        assertEquals(0L, RecordingSafetyPolicy.remainingMs(300_000_000L, bits))
        assertEquals(600_000L, RecordingSafetyPolicy.remainingMs(900_000_000L, bits))
        assertEquals(0L, RecordingSafetyPolicy.remainingMs(10_000_000L, bits))
        assertEquals(0L, RecordingSafetyPolicy.remainingMs(900_000_000L, 0L))
    }

    @Test fun soundAddsToTheExpectedBitrate() {
        val quiet = VideoSettings(audio = false)
        assertEquals(VideoSettings.AUDIO_BITRATE.toLong(),
            VideoSettings().expectedBitsPerSecond() - quiet.expectedBitsPerSecond())
        assertEquals(quiet.expectedBitsPerSecond() / 8 * 1800, quiet.estimatedPartBytes(true))
    }
}
