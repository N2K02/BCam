package com.bcam.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.bcam.app.RecordingStatus.Phase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Records real files with the emulator's camera, the way a tap on the icon does. */
@RunWith(AndroidJUnit4::class)
class RecordingInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext

    @Before fun prepare() {
        buildList {
            add(Manifest.permission.CAMERA)
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.forEach { instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it) }
        VideoSettings(resolution = 720, preferHevc = false, overlayEnabled = false).save(context)
        RecordingLibrary.recent(context).forEach { RecordingLibrary.delete(context, it) }
    }

    @After fun stopRecorder() {
        if (RecordService.isRunning) command(RecordService.ACTION_STOP)
        waitFor(Phase.IDLE)
    }

    private fun command(action: String) {
        context.startService(Intent(context, RecordService::class.java).setAction(action))
    }

    private fun waitFor(phase: Phase, timeoutMs: Long = 40_000L) {
        val end = SystemClock.elapsedRealtime() + timeoutMs
        while (RecordingStatus.state.value.phase != phase && SystemClock.elapsedRealtime() < end) SystemClock.sleep(100)
        assertEquals("Recorder: " + RecordingStatus.state.value, phase, RecordingStatus.state.value.phase)
    }

    /** Home stays in front, so Android allows the camera service to start. */
    private fun openHome() {
        instrumentation.startActivitySync(Intent(context, SettingsActivity::class.java)
            .setAction(SettingsActivity.ACTION_OPEN_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun startFromIcon() {
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitFor(Phase.RECORDING)
    }

    @Test fun recordPauseResumeAndStopSavesOnePlayableVideo() {
        openHome()
        startFromIcon()
        SystemClock.sleep(3_000)
        command(RecordService.ACTION_PAUSE)
        waitFor(Phase.PAUSED)
        SystemClock.sleep(1_000)
        command(RecordService.ACTION_RESUME)
        waitFor(Phase.RECORDING)
        SystemClock.sleep(2_000)
        command(RecordService.ACTION_STOP)
        waitFor(Phase.IDLE)
        val videos = RecordingLibrary.recent(context)
        assertEquals(1, videos.size)
        assertTrue("size " + videos[0].sizeBytes, videos[0].sizeBytes > 10_000L)
        assertTrue("duration " + videos[0].durationMs, videos[0].durationMs in 2_000L..12_000L)
        assertTrue(RecordingLibrary.delete(context, videos[0]))
        assertTrue(RecordingLibrary.recent(context).isEmpty())
    }

    /** The camera switch closes the file, like a camera taken by another app does. */
    @Test fun interruptedPauseWaitsForResumeAndSecondSessionStartsFresh() {
        openHome()
        startFromIcon()
        SystemClock.sleep(2_000)
        command(RecordService.ACTION_PAUSE)
        waitFor(Phase.PAUSED)
        command(RecordService.ACTION_APPLY_SETTINGS)
        SystemClock.sleep(6_000) // longer than the automatic retry
        waitFor(Phase.PAUSED, 0L)
        assertEquals("No second file may start during a pause", 1, RecordingLibrary.recent(context).size)
        command(RecordService.ACTION_RESUME)
        waitFor(Phase.RECORDING)
        assertEquals(2, RecordingStatus.state.value.part)
        SystemClock.sleep(2_000)
        command(RecordService.ACTION_STOP)
        waitFor(Phase.IDLE)
        assertEquals(2, RecordingLibrary.recent(context).size)

        startFromIcon()
        assertEquals("A new session counts its files from 1", 1, RecordingStatus.state.value.part)
    }

    @Test fun recognisesACatOnThePhoneItself() {
        val cat = instrumentation.context.assets.open("cat.jpg").use(BitmapFactory::decodeStream)
        VideoRecognizer(context).use { recognizer ->
            recognizer.look(cat)
            val began = SystemClock.elapsedRealtime()
            val (seen, brightness) = recognizer.look(cat)
            android.util.Log.i("BCam", "One picture took ${SystemClock.elapsedRealtime() - began} ms")
            assertEquals("cat", seen.maxBy { it.certainty }.name)
            assertTrue("brightness $brightness", brightness in 60..200)
            assertTrue("native app library available", NativeApp.AVAILABLE)
            assertEquals("Real recognizer used bounded direct bitmap path", 2, recognizer.directTensorFrames)
            assertEquals("No fallback Java pixel array needed", 0, recognizer.fallbackTensorFrames)
        }
        cat.recycle()
    }

    @Test fun finishedVideoGetsLookedAtOnce() {
        openHome()
        startFromIcon()
        SystemClock.sleep(3_000)
        command(RecordService.ACTION_STOP)
        waitFor(Phase.IDLE)
        val name = RecordingLibrary.recent(context).single().name
        assertEquals(false, VideoTagService.work(context) { false })
        assertTrue(name in VideoTagStore.all(context))
        // Tags leave with their video.
        RecordingLibrary.delete(context, RecordingLibrary.recent(context).single())
        VideoTagService.work(context) { false }
        assertTrue(VideoTagStore.all(context).isEmpty())
    }
}
