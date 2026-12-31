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
        fun filters(all: Collection<VideoTags>): List<String> {
            val counts = all.flatMap { it.things.distinct() + if (it.dark) listOf(DARK) else emptyList() }.groupingBy { it }.eachCount()
            return counts.entries.filter { it.value < all.size }
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).map { it.key }.take(6)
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
    fun moments(durationMs: Long): List<Long> = when {
        durationMs <= 0L -> listOf(0L)
        durationMs < PICTURES * 1000L -> (0 until 3).map { durationMs * (2 * it + 1) / 6 }
        else -> (0 until PICTURES).map { durationMs * (2 * it + 1) / (2 * PICTURES) }
    }

    /** A thing counts when it is seen twice, or once beyond doubt. */
    fun tags(pictures: List<List<Seen>>, brightness: List<Int>): VideoTags {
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
