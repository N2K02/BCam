package com.bcam.app

import com.bcam.app.AutoQualityPolicy.Level
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoQualityPolicyTest {
    private val hour = 3_600_000L
    private val best = VideoSettings(resolution = 2160, fps = 60, quality = 2)

    @Test fun healthyPhoneKeepsTheChosenQuality() {
        assertEquals(Level.CHOSEN, AutoQualityPolicy.level(0, 80, false, hour))
        assertEquals(Level.CHOSEN, AutoQualityPolicy.level(2, 10, true, hour))
        assertEquals(Level.CHOSEN, AutoQualityPolicy.level(0, null, false, hour))
        assertEquals(best, AutoQualityPolicy.apply(best, Level.CHOSEN))
    }

    @Test fun heatBatteryAndSpaceEachEaseOff() {
        assertEquals(Level.LIGHTER, AutoQualityPolicy.level(3, 80, false, hour))
        assertEquals(Level.LIGHTEST, AutoQualityPolicy.level(4, 80, true, hour))
        assertEquals(Level.LIGHTER, AutoQualityPolicy.level(0, 15, false, hour))
        assertEquals(Level.LIGHTER, AutoQualityPolicy.level(0, 80, false, 5 * 60_000L))
    }

    @Test fun lighterVideoReallyIsLighterAndKeepsEverythingElse() {
        val lighter = AutoQualityPolicy.apply(best, Level.LIGHTER)
        val lightest = AutoQualityPolicy.apply(best, Level.LIGHTEST)
        assertTrue(lighter.expectedBitsPerSecond() < best.expectedBitsPerSecond() / 4)
        assertTrue(lightest.expectedBitsPerSecond() < lighter.expectedBitsPerSecond())
        assertEquals(best.copy(resolution = 1080, fps = 30, quality = 0), lighter)
        // Never more than was asked for.
        val small = VideoSettings(resolution = 720, fps = 24, quality = 0)
        assertEquals(small, AutoQualityPolicy.apply(small, Level.LIGHTER))
    }

    @Test fun neverGoesBackUpDuringARecordingAndNeverRestartsForNothing() {
        assertNull(AutoQualityPolicy.next(best, Level.LIGHTER, Level.CHOSEN))
        assertNull(AutoQualityPolicy.next(best, Level.LIGHTER, Level.LIGHTER))
        assertEquals(720, AutoQualityPolicy.next(best, Level.LIGHTER, Level.LIGHTEST)?.resolution)
        val small = VideoSettings(resolution = 720, fps = 24, quality = 0)
        assertNull(AutoQualityPolicy.next(small, Level.CHOSEN, Level.LIGHTEST))
    }
}
