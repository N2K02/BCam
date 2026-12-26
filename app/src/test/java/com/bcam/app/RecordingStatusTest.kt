package com.bcam.app

import com.bcam.app.RecordingStatus.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingStatusTest {
    @Test fun phaseFollowsTheRecorder() {
        assertEquals(Phase.IDLE, RecordingStatus.phase(running = false, stopping = true, recording = true, paused = true))
        assertEquals(Phase.SAVING, RecordingStatus.phase(running = true, stopping = true, recording = true, paused = false))
        assertEquals(Phase.PREPARING, RecordingStatus.phase(running = true, stopping = false, recording = false, paused = false))
        assertEquals(Phase.RECORDING, RecordingStatus.phase(running = true, stopping = false, recording = true, paused = false))
        assertEquals(Phase.PAUSED, RecordingStatus.phase(running = true, stopping = false, recording = true, paused = true))
    }

    @Test fun lostCameraDuringAPauseStillReadsAsPaused() =
        assertEquals(Phase.PAUSED, RecordingStatus.phase(running = true, stopping = false, recording = false, paused = true))

    @Test fun timerRunsOnlyWhileRecording() {
        val live = RecordingStatus.Snapshot(Phase.RECORDING, timerBaseWall = 1_000L)
        assertEquals(4_000L, live.elapsedMs(5_000L))
        assertEquals(0L, live.elapsedMs(500L))
        assertEquals(2_500L, RecordingStatus.Snapshot(Phase.PAUSED, timerBaseWall = 1_000L, frozenMs = 2_500L).elapsedMs(99_000L))
        assertEquals(0L, RecordingStatus.Snapshot(Phase.SAVING, timerBaseWall = 1_000L).elapsedMs(5_000L))
        assertFalse(RecordingStatus.Snapshot().active)
        assertTrue(live.active)
    }
}
