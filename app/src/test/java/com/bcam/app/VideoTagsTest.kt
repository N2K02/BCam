package com.bcam.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VideoTagsTest {
    private fun seen(name: String, certainty: Float) = Seen(name, certainty)
    private val bright = List(8) { 120 }

    @Test fun aThingCountsWhenSeenTwiceOrBeyondDoubt() {
        val tags = VideoTagPolicy.tags(listOf(
            listOf(seen("dog", 0.55f), seen("person", 0.9f)), listOf(seen("dog", 0.6f), seen("car", 0.6f)),
            listOf(seen("bird", 0.4f)), listOf(seen("bird", 0.4f)), listOf(seen("chair", 0.75f))), bright)
        assertEquals(listOf("dog", "person", "chair"), tags.things)
        assertEquals("Dog, person, chair", tags.label)
        // Two dogs in one picture are still one picture.
        assertTrue(VideoTagPolicy.tags(listOf(listOf(seen("dog", 0.6f), seen("dog", 0.6f))), bright).things.isEmpty())
    }

    @Test fun darkVideosAreSaidToBeDarkAndNothingIsDeleted() {
        assertTrue(VideoTagPolicy.tags(emptyList(), listOf(3, 5, 4, 90)).dark)
        assertFalse(VideoTagPolicy.tags(emptyList(), listOf(3, 5, 80, 90)).dark)
        assertFalse(VideoTagPolicy.tags(emptyList(), emptyList()).dark)
        assertEquals(VideoTags.DARK, VideoTags(emptyList(), true).label)
        assertNull(VideoTags(emptyList(), false).label)
        val source = listOf(File("app/src/main/java/com/bcam/app/VideoRecognizer.kt"), File("src/main/java/com/bcam/app/VideoRecognizer.kt")).first { it.isFile }.readText()
        assertFalse(source.contains("RecordingLibrary.delete"))
        assertFalse(Regex("java\\.net|openConnection|Socket").containsMatchIn(source))
    }

    @Test fun looksAtMomentsInsideTheVideo() {
        for (length in listOf(1L, 900L, 5_000L, 30 * 60_000L)) {
            val moments = VideoTagPolicy.moments(length)
            assertTrue("$length: $moments", moments.all { it in 0..length } && moments == moments.sorted())
            assertTrue(moments.size <= VideoTagPolicy.PICTURES)
        }
        assertEquals(listOf(0L), VideoTagPolicy.moments(0L))
    }

    @Test fun brightnessOfPlainPictures() {
        assertEquals(0, VideoTagPolicy.brightness(IntArray(64) { 0xFF000000.toInt() }))
        assertEquals(255, VideoTagPolicy.brightness(IntArray(64) { -1 }))
        assertEquals(0, VideoTagPolicy.brightness(IntArray(0)))
    }

    @Test fun tagsSurviveBeingSaved() {
        for (tags in listOf(VideoTags(listOf("person", "dog"), false), VideoTags(emptyList(), true), VideoTags(emptyList(), false)))
            assertEquals(tags, VideoTags.decode(tags.encode()))
        assertNull(VideoTags.decode("nonsense"))
    }

    @Test fun filtersLeaveOutWhatIsInEveryVideo() {
        val all = listOf(VideoTags(listOf("person", "dog"), false), VideoTags(listOf("person", "car"), false), VideoTags(listOf("person", "dog"), true))
        assertEquals(listOf("dog", VideoTags.DARK, "car"), VideoTags.filters(all))
        assertTrue(all[2].matches(VideoTags.DARK) && all[0].matches(null) && !all[1].matches("dog"))
        assertTrue(VideoTags.filters(emptyList()).isEmpty())
    }

    @Test fun everyKindTheModelKnowsHasItsPlace() {
        val names = VideoRecognizer.NAMES
        assertEquals(90, names.size)
        assertEquals("person", names[0])
        assertEquals("cat", names[16])
        assertEquals("cup", names[46])
        assertEquals("toothbrush", names[89])
    }
}
