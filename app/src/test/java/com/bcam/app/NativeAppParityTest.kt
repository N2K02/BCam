package com.bcam.app

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class NativeAppParityTest {
    @Test fun pixelTensorMatchesOriginalAndRejectsMalformedBuffers() {
        val pixels = IntArray(102400) { it * 0xff12a5ab.toInt() }
        val input = java.nio.ByteBuffer.allocateDirect(307200)
        val brightness = PixelPreparation.fill(pixels, input)
        assertEquals(VideoTagPolicy.brightness(pixels), brightness)
        for (p in pixels) {
            assertEquals((p shr 16).toByte(), input.get())
            assertEquals((p shr 8).toByte(), input.get())
            assertEquals(p.toByte(), input.get())
        }
        if (java.lang.Boolean.getBoolean("n2k02.native.required")) assertTrue("native library must load", NativeApp.AVAILABLE)
        assumeTrue(NativeApp.AVAILABLE)
        assertEquals(-1, NativeApp.packRgb(IntArray(1), input))
        assertEquals(-1, NativeApp.packRgb(pixels, java.nio.ByteBuffer.allocate(307200)))
        assertEquals(-1, NativeApp.packRgb(pixels, java.nio.ByteBuffer.allocateDirect(1)))
        assertEquals(-1, NativeApp.packBitmap(null, input)) // Android-only fast path is optional
    }
    @Test fun nativeVideoRankingMatchesFallbackAcrossBoundedFrames() {
        if (java.lang.Boolean.getBoolean("n2k02.native.required")) assertTrue(NativeApp.AVAILABLE)
        val rng = java.util.Random(42)
        repeat(2000) {
            val pictures = List(rng.nextInt(9)) { List(rng.nextInt(26)) {
                Seen("label_" + rng.nextInt(50), listOf(.49f,.5f,.6f,.7f,.9f,1f,Float.NaN,Float.POSITIVE_INFINITY)[rng.nextInt(8)])
            } }
            val brightness = List(rng.nextInt(9)) { rng.nextInt(30) }
            assertEquals(VideoTagPolicy.tags(pictures, brightness, native = false), VideoTagPolicy.tags(pictures, brightness))
        }
        assumeTrue(NativeApp.AVAILABLE)
        assertEquals(-1, NativeApp.rankVideo(intArrayOf(0), floatArrayOf(.8f), intArrayOf(2), intArrayOf(), IntArray(5)))
        assertEquals(-1, NativeApp.rankVideo(intArrayOf(200), floatArrayOf(.8f), intArrayOf(1), intArrayOf(), IntArray(5)))
    }
    @Test fun nativeVideoFacetsPreserveDistinctLabelsAndLexicalTies() {
        if (java.lang.Boolean.getBoolean("n2k02.native.required")) assertTrue(NativeApp.AVAILABLE)
        assumeTrue(NativeApp.AVAILABLE)
        val rng=java.util.Random(63)
        for (size in 0..256) {
            val all=List(size) {
                VideoTags(List(rng.nextInt(8)) { if(rng.nextInt(10)==0)VideoTags.DARK else "label_"+rng.nextInt(90) },rng.nextBoolean())
            }
            assertEquals(VideoTags.filters(all,false),VideoTags.filters(all))
        }
        val huge=List(2049){VideoTags(listOf("person","dog"),it%2==0)}
        assertEquals(VideoTags.filters(huge,false),VideoTags.filters(huge))
        val result=IntArray(6){-99}
        assertEquals(-1,NativeApp.rankFacets(intArrayOf(0),intArrayOf(2),1,-1,result))
        assertArrayEquals(IntArray(6){-99},result)
    }

    @Test fun nativeFrameSchedulePreservesOldTimingWithoutOverflow() {
        if (java.lang.Boolean.getBoolean("n2k02.native.required")) assertTrue(NativeApp.AVAILABLE)
        assumeTrue(NativeApp.AVAILABLE)
        for(duration in listOf(-100L,0L,1L,7999L,8000L,8001L,60000L,Long.MAX_VALUE/1000)) {
            assertArrayEquals(VideoTagPolicy.sampleTimesUs(duration,false),VideoTagPolicy.sampleTimesUs(duration))
        }
        assertNull(NativeApp.sampleTimes(Long.MAX_VALUE/1000+1))
        assertNull(VideoTagPolicy.sampleTimesUs(Long.MAX_VALUE/1000+1,false))
    }

}
