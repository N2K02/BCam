package com.bcam.app

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Recognises everyday things in a picture. EfficientDet-Lite0 (Apache-2.0) is part of the app and
 * runs on the phone's processor, so no picture is ever sent anywhere and it works without internet.
 */
internal class VideoRecognizer(context: Context) : AutoCloseable {
    private val modelBuffer = ModelBuffers.load(
        mapped = {
            context.assets.openFd(MODEL).use { asset ->
                asset.createInputStream().use { stream ->
                    ModelBuffers.map(stream.channel, asset.startOffset, asset.declaredLength)
                }
            }
        },
        stream = { context.assets.open(MODEL) },
        onMode = { mode, bytes -> Log.i(TAG, "Model buffer mode=$mode bytes=$bytes") },
    )
    private val interpreter = Interpreter(modelBuffer, Interpreter.Options().setNumThreads(2))
    private val input = ByteBuffer.allocateDirect(SIDE * SIDE * 3).order(ByteOrder.nativeOrder())
    // Only allocate the 400 KiB Java array for an unsupported bitmap/native fallback.
    private val pixels by lazy { IntArray(SIDE * SIDE) }
    internal var directTensorFrames = 0
        private set
    internal var fallbackTensorFrames = 0
        private set
    // One recognizer runs serially on the tagging worker; keep tensor storage across frames.
    private val places = Array(1) { Array(RESULTS) { FloatArray(4) } }
    private val kinds = Array(1) { FloatArray(RESULTS) }
    private val certainty = Array(1) { FloatArray(RESULTS) }
    private val count = FloatArray(1)
    private val batch = VideoTensorBatch(NAMES)
    private val singlePictureAccepted by lazy { IntArray(RESULTS) }
    private val inputs = arrayOf<Any>(input)
    private val outputs: Map<Int, Any> = mapOf(0 to places, 1 to kinds, 2 to certainty, 3 to count)

    /** What is in [picture], and how bright it is. */
    private fun sample(picture: Bitmap): Int {
        val small = Bitmap.createScaledBitmap(picture, SIDE, SIDE, true)
        val brightness = try {
            // getPixels converts to unpremultiplied sRGB. The direct path is equivalent only
            // for sRGB RGBA_8888 with all alpha bytes opaque; Rust checks every alpha.
            input.rewind()
            val direct = if (small.config == Bitmap.Config.ARGB_8888 && small.colorSpace?.isSrgb == true && NativeApp.AVAILABLE) {
                try { NativeApp.packBitmap(small, input) } catch (_: LinkageError) { -1 } catch (_: RuntimeException) { -1 }
            } else -1
            if (direct >= 0) {
                directTensorFrames++
                input.rewind()
                direct
            } else {
                fallbackTensorFrames++
                small.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
                PixelPreparation.fill(pixels, input)
            }
        } finally { if (small !== picture) small.recycle() }
        // The interpreter overwrites all output tensors. Reset count defensively.
        count[0] = 0f
        interpreter.runForMultipleInputsOutputs(inputs, outputs)
        return brightness
    }

    /** Single-picture diagnostics retain the original model-output contract.
     * Video scans use the raw tensor batch, never this per-picture object path. */
    fun look(picture: Bitmap): Pair<List<Seen>, Int> {
        val brightness = sample(picture)
        val valid = DetectionOutputs.select(kinds[0], certainty[0], count[0], NAMES.size, singlePictureAccepted)
        val seen = (0 until valid).mapNotNull { index ->
            val i = singlePictureAccepted[index]
            NAMES.getOrNull(kinds[0][i].toInt())?.takeIf(String::isNotEmpty)?.let { Seen(it, certainty[0][i]) }
        }
        return seen to brightness
    }

    /** Looks at a few moments of the video. Null when it can't be opened. */
    fun look(context: Context, video: RecordedVideo, stop: () -> Boolean = { false }): VideoTags? {
        val source = MediaMetadataRetriever()
        try {
            if (video.file != null) source.setDataSource(video.file.absolutePath) else source.setDataSource(context, video.uri)
            val duration = source.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return null
            batch.reset()
            val sampling = VideoTagPolicy.sampleTimesUs(duration) ?: return null
            for (at in sampling) {
                if (stop()) return null
                val option = MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                val picture = if (Build.VERSION.SDK_INT >= 27) source.getScaledFrameAtTime(at, option, 640, 640)
                    else source.getFrameAtTime(at, option)
                if (picture != null) {
                    try {
                        val brightness = sample(picture)
                        batch.append(kinds[0], certainty[0], count[0], brightness)
                    } finally { picture.recycle() }
                }
                if (stop()) return null
            }
            val tags = batch.finish()
            if (batch.rankedNatively) Log.i(TAG, "Video tensor batch ranked natively")
            return tags
        } catch (error: Exception) {
            Log.w(TAG, "A video could not be looked at", error)
            return null
        } finally {
            runCatching { source.release() }
        }
    }

    override fun close() = interpreter.close()

    companion object {
        private const val TAG = "BCam"
        private const val MODEL = "what_is_in_it.tflite"
        private const val SIDE = 320
        private const val RESULTS = 25
        /** The 90 kinds the model knows, in its own order; empty where it has no name for one. */
        internal val NAMES = ("person,bicycle,car,motorcycle,airplane,bus,train,truck,boat,traffic light,fire hydrant,,stop sign," +
            "parking meter,bench,bird,cat,dog,horse,sheep,cow,elephant,bear,zebra,giraffe,,backpack,umbrella,,,handbag,tie,suitcase," +
            "frisbee,skis,snowboard,ball,kite,baseball bat,baseball glove,skateboard,surfboard,tennis racket,bottle,,wine glass,cup," +
            "fork,knife,spoon,bowl,banana,apple,sandwich,orange,broccoli,carrot,hot dog,pizza,donut,cake,chair,couch,potted plant,bed,," +
            "dining table,,,toilet,,tv,laptop,mouse,remote,keyboard,cell phone,microwave,oven,toaster,sink,refrigerator,,book,clock," +
            "vase,scissors,teddy bear,hair drier,toothbrush").split(',')
    }
}

/** Tags by file name, kept only for videos that still exist. */
internal object VideoTagStore {
    /** Goes up when new tags are saved, so an open Home shows them. */
    val revision = MutableStateFlow(0)
    private fun prefs(context: Context) = context.getSharedPreferences("video_tags", Context.MODE_PRIVATE)

    fun all(context: Context): Map<String, VideoTags> =
        prefs(context).all.mapNotNull { (name, value) -> (value as? String)?.let(VideoTags::decode)?.let { name to it } }.toMap()

    fun put(context: Context, name: String, tags: VideoTags) {
        prefs(context).edit().putString(name, tags.encode()).apply()
        revision.value++
    }

    fun keepOnly(context: Context, names: Set<String>) {
        val gone = prefs(context).all.keys - names
        if (gone.isNotEmpty()) prefs(context).edit().apply { gone.forEach { remove(it) } }.apply()
    }
}

/** Looks at new videos once the camera is off and the battery isn't low. */
class VideoTagService : JobService() {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "video-tags") }
    private val generation = AtomicLong()

    override fun onStartJob(params: JobParameters): Boolean {
        val token = generation.incrementAndGet()
        worker.execute {
            // Background priority: the phone's small cores are plenty for this.
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            val later = runCatching { work(this) { generation.get() != token || RecordService.isRunning } }
                .onFailure { Log.w("BCam", "Videos could not be looked at", it) }.getOrDefault(false)
            if (generation.get() == token) jobFinished(params, later)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { generation.incrementAndGet(); return true }

    override fun onDestroy() { generation.incrementAndGet(); worker.shutdown(); super.onDestroy() }

    companion object {
        private const val JOB_ID = 51

        /** True when it had to stop before every video was done. */
        internal fun work(context: Context, stop: () -> Boolean): Boolean {
            val videos = RecordingLibrary.recent(context)
            VideoTagStore.keepOnly(context, videos.mapTo(HashSet()) { it.name })
            val known = VideoTagStore.all(context).keys
            val fresh = videos.filter { it.name !in known }
            if (fresh.isEmpty()) return false
            if (stop()) return true
            VideoRecognizer(context).use { recognizer ->
                fresh.forEach { video ->
                    if (stop()) return true
                    val began = SystemClock.elapsedRealtime()
                    var cancelled = false
                    val tags = recognizer.look(context, video) {
                        if (stop()) cancelled = true
                        cancelled
                    }
                    if (cancelled || stop()) return true
                    val completed = tags ?: VideoTags(emptyList(), dark = false)
                    VideoTagStore.put(context, video.name, completed)
                    Log.i("BCam", "Looked at a video in ${SystemClock.elapsedRealtime() - began} ms: ${completed.things.size} things, dark ${completed.dark}")
                }
            }
            return false
        }

        fun schedule(context: Context) {
            if (!VideoSettings.load(context).recognizeVideos) return
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (jobs.getPendingJob(JOB_ID) != null) return
            jobs.schedule(JobInfo.Builder(JOB_ID, ComponentName(context, VideoTagService::class.java))
                .setRequiresBatteryNotLow(true).build())
        }
    }
}
