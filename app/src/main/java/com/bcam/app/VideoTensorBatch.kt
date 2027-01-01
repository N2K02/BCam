package com.bcam.app

/**
 * Reused for every video by the serial recognizer. Keep only 8 × 25 raw detections,
 * never pictures, labels, model objects or per-frame JNI results in the scan.
 */
internal class VideoTensorBatch(private val names: List<String>) {
    private val kinds = FloatArray(FRAMES * OUTPUTS)
    private val scores = FloatArray(FRAMES * OUTPUTS)
    private val counts = FloatArray(FRAMES)
    private val brightness = IntArray(FRAMES)
    // Canonical class ID also handles gaps and any repeated labels in the model metadata.
    private val classes = IntArray(names.size) { i -> if (names[i].isEmpty()) -1 else names.indexOf(names[i]) }
    private val result = IntArray(5)
    private var frames = 0
    var rankedNatively = false
        private set

    init { require(names.size in 1..200) }

    fun reset() { frames = 0; rankedNatively = false }

    fun append(kind: FloatArray, score: FloatArray, count: Float, light: Int) {
        check(frames < FRAMES && kind.size == OUTPUTS && score.size == OUTPUTS)
        kind.copyInto(kinds, frames * OUTPUTS)
        score.copyInto(scores, frames * OUTPUTS)
        counts[frames] = count
        brightness[frames] = light
        frames++
    }

    fun finish(native: Boolean = true): VideoTags? {
        if (frames == 0) return null
        rankedNatively = false
        if (native && NativeApp.AVAILABLE) {
            val found = try { NativeApp.rankModelVideo(kinds, scores, counts, brightness, frames, classes, result) }
                catch (_: LinkageError) { -1 }
            if (found in 0..4 && result[0] in 0..1 &&
                (1..found).all { result[it] in names.indices && classes[result[it]] == result[it] }) {
                rankedNatively = true
                return VideoTags(List(found) { names[result[it + 1]] }, result[0] == 1)
            }
        }
        // Only when native is unavailable, replay the original checked model-output path.
        val accepted = IntArray(OUTPUTS)
        val pictures = List(frames) { frame ->
            val start = frame * OUTPUTS
            val k = kinds.copyOfRange(start, start + OUTPUTS)
            val s = scores.copyOfRange(start, start + OUTPUTS)
            val valid = DetectionOutputs.select(k, s, counts[frame], names.size, accepted, native = false)
            (0 until valid).mapNotNull { index ->
                val i = accepted[index]
                names[k[i].toInt()].takeIf(String::isNotEmpty)?.let { Seen(it, s[i]) }
            }
        }
        return VideoTagPolicy.tags(pictures, List(frames) { brightness[it] }, native = false)
    }

    companion object {
        private const val FRAMES = 8
        private const val OUTPUTS = 25
    }
}
