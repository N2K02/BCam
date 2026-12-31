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
    }
}
