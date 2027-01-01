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
}
