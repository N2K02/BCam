package com.bcam.app

import java.nio.ByteBuffer

/** One bounded transfer from a scaled ARGB frame to the LiteRT RGB tensor. */
internal object PixelPreparation {
    fun fill(pixels: IntArray, input: ByteBuffer): Int {
        input.rewind()
        val native = if (NativeApp.AVAILABLE) {
            try { NativeApp.packRgb(pixels, input) } catch (_: LinkageError) { -1 }
        } else -1
        if (native >= 0) {
            input.rewind()
            return native
        }
        pixels.forEach { p ->
            input.put((p shr 16).toByte())
            input.put((p shr 8).toByte())
            input.put(p.toByte())
        }
        input.rewind()
        return VideoTagPolicy.brightness(pixels)
    }
}
