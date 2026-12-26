package com.bcam.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingPausePolicyTest {
    @Test fun showsPauseBeforeRecordingAndResumeForQueuedOrPaused() {
        assertFalse(RecordingPausePolicy.showsResume(paused = false, pendingPause = false))
        assertTrue(RecordingPausePolicy.showsResume(paused = false, pendingPause = true))
        assertTrue(RecordingPausePolicy.showsResume(paused = true, pendingPause = false))
        assertTrue(RecordingPausePolicy.showsResume(paused = true, pendingPause = true))
    }

    @Test fun interruptedPauseNeverStartsFilmingAgainByItself() {
        assertTrue(RecordingPausePolicy.staysPausedAfterInterruption(paused = true, sessionEnding = false))
        assertFalse(RecordingPausePolicy.staysPausedAfterInterruption(paused = false, sessionEnding = false))
        assertFalse(RecordingPausePolicy.staysPausedAfterInterruption(paused = true, sessionEnding = true))
    }

    /** Every automatic restart goes through startPart(), which must respect the user's pause. */
    @Test fun recorderChecksThePauseBeforeOpeningTheCamera() {
        val path = "app/src/main/java/com/bcam/app/RecordService.kt"
        val source = listOf(java.io.File(path), java.io.File("../$path")).first { it.isFile }.readText()
        val start = source.substringAfter("private fun startPart()").substringBefore("openCamera(id)")
        assertTrue(start.contains("if (waitingForResume) {"))
        assertTrue(start.indexOf("if (waitingForResume) {") < start.indexOf("pickCamera()"))
        val finish = source.substringAfter("private fun finishPart(").substringBefore("private fun isPlayable(")
        assertTrue(finish.contains("staysPausedAfterInterruption(paused, stopped)"))
        assertTrue(finish.contains("waitingForResume = holdPause"))
    }

    @Test fun pauseWaitsForInitialRecorderWarmupButNeverAddsUnnecessaryDelay() {
        assertEquals(750L, RecordingPausePolicy.pauseDelayMs(1000, 1000))
        assertEquals(200L, RecordingPausePolicy.pauseDelayMs(1000, 1550))
        assertEquals(0L, RecordingPausePolicy.pauseDelayMs(1000, 1750))
        assertEquals(0L, RecordingPausePolicy.pauseDelayMs(1000, 2500))
    }
}
