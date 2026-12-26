package com.bcam.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What the recorder is doing, published by [RecordService] for Home and the quick tile. */
internal object RecordingStatus {
    enum class Phase { IDLE, PREPARING, RECORDING, PAUSED, SAVING }

    data class Snapshot(
        val phase: Phase = Phase.IDLE,
        val part: Int = 0,
        /** Wall clock start of the current file, moved forward by its pauses. */
        val timerBaseWall: Long = 0L,
        /** Recorded time when the timer stands still. */
        val frozenMs: Long = 0L,
        val detail: String = "",
    ) {
        val active: Boolean get() = phase != Phase.IDLE

        fun elapsedMs(nowWall: Long): Long = when (phase) {
            Phase.RECORDING -> (nowWall - timerBaseWall).coerceAtLeast(0L)
            Phase.PAUSED -> frozenMs
            else -> 0L
        }
    }

    private val flow = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = flow

    fun publish(snapshot: Snapshot) { flow.value = snapshot }

    fun phase(running: Boolean, stopping: Boolean, recording: Boolean, paused: Boolean): Phase = when {
        !running -> Phase.IDLE
        stopping -> Phase.SAVING
        paused -> Phase.PAUSED
        recording -> Phase.RECORDING
        else -> Phase.PREPARING
    }
}
