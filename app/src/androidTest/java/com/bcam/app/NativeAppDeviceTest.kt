package com.bcam.app

import org.junit.Assert.*
import org.junit.Test

/** Synthetic native-load test runs against the actual signed release APK, without phone data. */
class NativeAppDeviceTest {
    @Test fun nativeKernelLoadsAndMatchesExpectedOutput() {
        assertTrue("native library must load in minified Android app", NativeApp.AVAILABLE)
        val pixels = IntArray(102400) { it * 0xff12a5ab.toInt() }
        val out = java.nio.ByteBuffer.allocateDirect(307200)
        val expected = pixels.indices.step(16).sumOf { i ->
            val p = pixels[i]
            ((299 * (p shr 16 and 255) + 587 * (p shr 8 and 255) + 114 * (p and 255)) / 1000).toLong()
        } / 6400
        assertEquals(expected.toInt(), NativeApp.packRgb(pixels, out))
        for (p in pixels) { assertEquals((p shr 16).toByte(), out.get()); assertEquals((p shr 8).toByte(), out.get()); assertEquals(p.toByte(), out.get()) }
        assertEquals(-1, NativeApp.packRgb(IntArray(1), out))
    }
}
