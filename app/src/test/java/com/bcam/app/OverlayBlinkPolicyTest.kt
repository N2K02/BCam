package com.bcam.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class OverlayBlinkPolicyTest {
    @Test fun onlyVisibleAttachedActiveRecordingBlinks() {
        for (interactive in listOf(false, true)) for (recording in listOf(false, true))
            for (attached in listOf(false, true))
                assertEquals(interactive && recording && attached,
                    OverlayBlinkPolicy.shouldBlink(interactive, recording, attached))
    }

    @Test fun noDisplayOnlyCallbacksForAnHourInDarkAndResumeOnWake() {
        // A blocked display-only timer posts nothing; recording safety checks are independent.
        var callbacks = 0
        repeat(3600000 / OverlayBlinkPolicy.INTERVAL_MS.toInt()) {
            if (OverlayBlinkPolicy.shouldBlink(false, true, true)) callbacks++
        }
        assertEquals(0, callbacks)
        assertTrue(OverlayBlinkPolicy.shouldBlink(true, true, true))
        assertFalse(OverlayBlinkPolicy.shouldBlink(true, false, true))
    }

    @Test fun serviceCancelsBlinkOnScreenOffAndKeepsWatchdog() {
        val code = listOf(
            File("src/main/java/com/bcam/app/OverlayControlService.kt"),
            File("app/src/main/java/com/bcam/app/OverlayControlService.kt")
        ).first { it.isFile }.readText()
        assertTrue(code.substringAfter("Intent.ACTION_SCREEN_OFF ->").substringBefore("Intent.ACTION_SCREEN_ON ->")
            .contains("stopBlinking()"))
        assertTrue(code.substringAfter("Intent.ACTION_SCREEN_ON ->").substringBefore("ACTION_STATUS_CHANGED ->")
            .contains("handler.post(refresh)"))
        assertTrue(code.contains("if (!blinking || !canBlink())"))
        assertTrue(code.contains("handler.postDelayed(this, 15_000L)"))
        assertTrue(code.contains("handler.removeCallbacks(blink)"))
    }
}
