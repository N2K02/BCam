package com.bcam.app

/** Bounded, fail-closed model output validation; native and Kotlin use the same rules. */
internal object DetectionOutputs {
    fun select(kinds: FloatArray, scores: FloatArray, count: Float, classes: Int, out: IntArray, native: Boolean = true): Int {
        require(kinds.size <= 25 && scores.size == kinds.size && out.size in kinds.size..25 && classes in 1..1000)
        if (native && NativeApp.AVAILABLE) {
            val result = try { NativeApp.filterDetections(kinds, scores, count, classes, out) } catch (_: LinkageError) { -1 }
            if (result in 0..kinds.size) return result
        }
        if (!count.isFinite() || count < 0f || count > kinds.size || count != count.toInt().toFloat()) return 0
        var kept = 0
        for (i in 0 until count.toInt()) {
            val kind = kinds[i]
            val score = scores[i]
            if (kind.isFinite() && kind >= 0f && kind < classes && kind == kind.toInt().toFloat() &&
                score.isFinite() && score in 0f..1f) out[kept++] = i
        }
        return kept
    }
}

/** Never return partial model samples if the recording/job is cancelled mid-scan. */
internal object VideoScan {
    fun <T> collect(moments: List<Long>, stop: () -> Boolean, sample: (Long) -> T?): List<T>? {
        val results = ArrayList<T>(moments.size)
        for (moment in moments) {
            if (stop()) return null
            val value = sample(moment)
            if (stop()) return null
            if (value != null) results += value
        }
        return results
    }
}
