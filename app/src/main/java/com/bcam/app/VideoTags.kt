package com.bcam.app

/** What BCam recognised in a video. [things] are most certain first. */
internal data class VideoTags(val things: List<String>, val dark: Boolean) {
    /** "Person, dog", or null when there is nothing worth saying. */
    val label: String? get() = when {
        dark && things.isEmpty() -> DARK
        things.isEmpty() -> null
        else -> things.joinToString(", ").replaceFirstChar(Char::uppercaseChar)
    }

    fun encode(): String = (if (dark) "1" else "0") + "|" + things.joinToString(",")

    companion object {
        const val DARK = "Very dark"
        fun decode(text: String): VideoTags? {
            val parts = text.split('|')
            if (parts.size != 2 || parts[0] !in setOf("0", "1")) return null
            return VideoTags(parts[1].split(',').filter(String::isNotEmpty), parts[0] == "1")
        }

        /** The names to filter by, commonest first, leaving out anything that is in every video. */
        fun filters(all: Collection<VideoTags>, native: Boolean = true): List<String> {
            if (native && NativeApp.AVAILABLE) nativeFilters(all)?.let { return it }
            val counts = all.flatMap { it.things.distinct() + if (it.dark) listOf(DARK) else emptyList() }.groupingBy { it }.eachCount()
            return counts.entries.filter { it.value < all.size }
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).map { it.key }.take(6)
        }
        /** Only sorted local label IDs cross JNI. One count per video; a dark
         * marker remains separate just as in the original list expression. */
        private fun nativeFilters(all: Collection<VideoTags>): List<String>? {
            if (all.size > 2048) return null
            val names = sortedSetOf<String>()
            var total = 0
            for (video in all) {
                if (video.things.size > 8192-total) return null
                total += video.things.size
                names.addAll(video.things)
                if (video.dark) names.add(DARK)
                if (names.size > 256) return null
            }
            val lexical = names.toList()
            val map = lexical.withIndex().associate { it.value to it.index }
            val ids = IntArray(total)
            val rows = IntArray(all.size)
            var offset = 0
            for ((index,video) in all.withIndex()) {
                rows[index] = if(video.dark) -video.things.size-1 else video.things.size
                for (name in video.things) ids[offset++]=map.getValue(name)
            }
            val out = IntArray(6)
            val count = try { NativeApp.rankFacets(ids,rows,lexical.size,map[DARK] ?: -1,out) }
                catch (_: LinkageError) { -1 }
            if (count !in 0..6 || (0 until count).any { out[it] !in lexical.indices } ||
                (0 until count).any { i -> (0 until i).any { j -> out[j] == out[i] } }) return null
            return List(count) { lexical[out[it]] }
        }
    }

    fun matches(filter: String?): Boolean = filter == null || filter in things || (filter == DARK && dark)
}

/** One thing the model saw in one picture. */
internal data class Seen(val name: String, val certainty: Float)

/** Turns what was seen in a few pictures into tags people can trust. */
internal object VideoTagPolicy {
    /** Pictures looked at per video, spread over its length. */
    const val PICTURES = 8
    private const val MAX_TAGS = 4
    private const val LIKELY = 0.5f
    private const val SURE = 0.7f
    /** Average brightness, 0..255, below which nothing can be made out. */
    private const val DARK_BELOW = 14

    /** Moments to look at, never the very first or last frame. */
    fun moments(durationMs: Long): List<Long> {
        if(durationMs <= 0L) return listOf(0L)
        val n=if(durationMs<PICTURES*1000L)3 else PICTURES
        val denominator=2*n
        // Split the product to avoid overflowing even corrupt metadata.
        return List(n) { i ->
            val multiplier=2*i+1
            durationMs/denominator*multiplier+(durationMs%denominator)*multiplier/denominator
        }
    }

    /** Android's decoder consumes microseconds. Reject an unrepresentable
     * metadata duration instead of wrapping into a negative seek. */
    fun sampleTimesUs(durationMs: Long, native: Boolean = true): LongArray? {
        if(durationMs>Long.MAX_VALUE/1000L) return null
        if(native && NativeApp.AVAILABLE) {
            val times=try { NativeApp.sampleTimes(durationMs) } catch (_: LinkageError) { null }
            val n=if(durationMs<=0L)1 else if(durationMs<PICTURES*1000L)3 else PICTURES
            val max=durationMs.coerceAtLeast(0L)*1000L
            if(times!=null&&times.size==n&&times.all{it in 0L..max} &&
                (1 until n).all { times[it]>=times[it-1] }) return times
        }
        return moments(durationMs).map{it*1000L}.toLongArray()
    }

    /** A thing counts when it is seen twice, or once beyond doubt. */
    fun tags(pictures: List<List<Seen>>, brightness: List<Int>, native: Boolean = true): VideoTags {
        // One bounded post-processing batch per video, not a JNI call per model result.
        if (native && NativeApp.AVAILABLE && pictures.size <= PICTURES && brightness.size <= PICTURES &&
            pictures.all { it.size <= 25 }) {
            val names = LinkedHashMap<String, Int>()
            val counts = IntArray(pictures.size) { pictures[it].size }
            val ids = IntArray(counts.sum())
            val scores = FloatArray(ids.size)
            var index = 0
            for (picture in pictures) for (seen in picture) {
                ids[index] = names.getOrPut(seen.name) { names.size }
                scores[index++] = seen.certainty
            }
            val result = IntArray(5)
            val count = try { NativeApp.rankVideo(ids, scores, counts, brightness.toIntArray(), result) }
                catch (_: LinkageError) { -1 }
            if (count in 0..MAX_TAGS && result[0] in 0..1 &&
                (1..count).all { result[it] in 0 until names.size }) {
                val labels = names.keys.toList()
                return VideoTags((1..count).map { labels[result[it]] }, result[0] == 1)
            }
        }
        val best = pictures.flatMap { picture ->
            picture.filter { it.certainty.isFinite() && it.certainty in LIKELY..1f }.groupBy { it.name }.map { (name, seen) -> Seen(name, seen.maxOf { it.certainty }) }
        }.groupBy { it.name }
        val things = best.filter { (_, seen) -> seen.size >= 2 || seen.any { it.certainty >= SURE } }
            .entries.sortedByDescending { (_, seen) -> seen.sumOf { it.certainty.toDouble() } }
            .take(MAX_TAGS).map { it.key }
        return VideoTags(things, brightness.isNotEmpty() && brightness.count { it < DARK_BELOW } * 4 >= brightness.size * 3)
    }

    /** Average brightness of ARGB pixels, looking at every 16th one. */
    fun brightness(pixels: IntArray): Int {
        var sum = 0L
        var count = 0
        for (i in pixels.indices step 16) {
            val p = pixels[i]
            sum += (299 * (p shr 16 and 255) + 587 * (p shr 8 and 255) + 114 * (p and 255)) / 1000
            count++
        }
        return if (count == 0) 0 else (sum / count).toInt()
    }
}
