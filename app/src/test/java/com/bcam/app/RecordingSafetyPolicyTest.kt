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
    @org.junit.Test fun nativePlanMatchesPortableAndHandlesOverflow() {
        if (java.lang.Boolean.getBoolean("n2k02.native.required")) org.junit.Assert.assertTrue(NativeApp.AVAILABLE)
        val random = java.util.Random(77)
        repeat(10000) {
            val free=if(it%37==0) Long.MIN_VALUE else if(it%43==0) Long.MAX_VALUE else random.nextLong().ushr(30)
            val bits=if(it%19==0) Long.MAX_VALUE else random.nextInt(100_000_000).toLong()
            val battery=random.nextInt(101).takeIf { it!=100 }
            val plugged=random.nextBoolean()
            val heat=random.nextInt(8)
            org.junit.Assert.assertEquals(RecordingSafetyPolicy.plan(free,bits,battery,plugged,heat,false),
                RecordingSafetyPolicy.plan(free,bits,battery,plugged,heat).copy(nativeUsed = false))
            org.junit.Assert.assertEquals(RecordingSafetyPolicy.remainingMs(free,bits,false),RecordingSafetyPolicy.remainingMs(free,bits))
            org.junit.Assert.assertEquals(RecordingSafetyPolicy.segmentBytes(bits,5,false),RecordingSafetyPolicy.segmentBytes(bits,5))
        }
        org.junit.Assert.assertEquals(RecordingSessionLimit(Long.MAX_VALUE-20,1,false).remainingMs(Long.MAX_VALUE-10),
            RecordingSessionLimit(Long.MAX_VALUE-20,1).remainingMs(Long.MAX_VALUE-10))
    }
    @org.junit.Test fun encoderPolicyNativeParity() {
        for(resolution in VideoSettings.RESOLUTIONS) for(fps in VideoSettings.FPS_OPTIONS) for(quality in 0..2) {
            val settings=VideoSettings(resolution=resolution,fps=fps,quality=quality)
            for(level in AutoQualityPolicy.Level.entries) org.junit.Assert.assertEquals(AutoQualityPolicy.apply(settings,level,false),AutoQualityPolicy.apply(settings,level))
            for(hevc in listOf(true,false)) org.junit.Assert.assertEquals(settings.videoBitrate(resolution*16/9,resolution,fps,hevc,false),settings.videoBitrate(resolution*16/9,resolution,fps,hevc))
        }
    }
}
