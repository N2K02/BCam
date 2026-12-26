package com.bcam.app

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeTextTest {
    @Test fun clockShowsHoursOnlyWhenNeeded() {
        assertEquals("0:00", HomeText.clock(-5))
        assertEquals("0:09", HomeText.clock(9_999))
        assertEquals("12:05", HomeText.clock(725_000))
        assertEquals("1:02:03", HomeText.clock(3_723_000))
    }

    @Test fun spaceIsReadableAtEverySize() {
        val minute = 60_000L
        assertEquals("No space left to record", HomeText.space(30_000L))
        assertEquals("Space for about 45 min", HomeText.space(45 * minute))
        assertEquals("Space for about 3 h 20 min", HomeText.space(200 * minute))
        assertEquals("Space for about 2 h", HomeText.space(120 * minute))
        assertEquals("Space for about 12 h", HomeText.space(12 * 60 * minute + 30 * minute))
        assertEquals("Space for more than 3 days", HomeText.space(3 * 24 * 60 * minute))
    }

    @Test fun setupDescribesTheNextRecording() {
        assertEquals("Back camera · 1080p · 30 fps · sound on · stops after 15 min",
            HomeText.setup(VideoSettings(), frontCamera = false))
        assertEquals("Front camera · 4K (2160p) · 60 fps · no sound · no time limit",
            HomeText.setup(VideoSettings(resolution = 2160, fps = 60, audio = false, autoStopMinutes = 0), frontCamera = true))
    }
}
