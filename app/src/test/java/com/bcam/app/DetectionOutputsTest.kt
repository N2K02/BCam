package com.bcam.app
import org.junit.Assert.*
import org.junit.Test

class DetectionOutputsTest {
    @Test fun rejectsMalformedModelOutputAndPreservesValidOrder() {
        val k = floatArrayOf(0f, Float.NaN, 2.5f, 3f, 4f, 5f, 200f, 6f)
        val s = floatArrayOf(.8f, .9f, .8f, Float.POSITIVE_INFINITY, 1.1f, -.2f, .7f, .6f)
        for (native in listOf(false, true)) {
            val out = IntArray(8)
            assertEquals(2, DetectionOutputs.select(k, s, 8f, 90, out, native))
            assertArrayEquals(intArrayOf(0, 7), out.copyOf(2))
            assertEquals(0, DetectionOutputs.select(k,s,Float.NaN,90,out,native))
            assertEquals(0, DetectionOutputs.select(k,s,8.5f,90,out,native))
        }
    }
    @Test fun nonfiniteOrOutOfRangeScoresCannotCreateTags() {
        val tags = VideoTagPolicy.tags(listOf(listOf(Seen("person", Float.POSITIVE_INFINITY), Seen("car", 1.5f), Seen("dog", .8f))), listOf(120))
        assertEquals(listOf("dog"), tags.things)
    }
    @Test fun cancellationNeverPublishesPartialScan() {
        var stopped = false
        var sampled = 0
        val result = VideoScan.collect(listOf(1L,2L,3L), { stopped }) {
            sampled++
            if (it == 2L) stopped = true
            it
        }
        assertNull(result)
        assertEquals(2, sampled)
        assertEquals(listOf(1L,3L), VideoScan.collect(listOf(1L,2L,3L), {false}) { if(it==2L)null else it })
    }
}
