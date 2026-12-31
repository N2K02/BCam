package com.bcam.app

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class ModelBuffersTest {
    @Test fun mappedEmbeddedAssetEqualsStreamFallback() {
        val model = ByteArray(45_631) { (it * 37).toByte() }
        val file = File.createTempFile("embedded-model", ".bin")
        val prefix = ByteArray(123) { 17 }
        try {
            file.writeBytes(prefix + model + ByteArray(31))
            val modes = mutableListOf<Pair<String, Int>>()
            val mapped = ModelBuffers.load(
                { file.inputStream().use { ModelBuffers.map(it.channel, prefix.size.toLong(), model.size.toLong()) } },
                { error("mapping should avoid all stream reads") },
                { mode, bytes -> modes += mode to bytes },
            )
            val copied = ModelBuffers.load({ throw IOException("compressed") },
                { ByteArrayInputStream(model) }, { mode, bytes -> modes += mode to bytes })
            assertTrue(mapped.isDirect)
            assertTrue(mapped.isReadOnly)
            assertTrue(copied.isDirect)
            assertEquals(ByteOrder.nativeOrder(), mapped.order())
            assertEquals(ByteOrder.nativeOrder(), copied.order())
            assertEquals(mapped.remaining(), copied.remaining())
            assertEquals(listOf("mapped" to model.size, "copied" to model.size), modes)
            assertArrayEquals(model, ByteArray(model.size).also(mapped::get))
            assertArrayEquals(model, ByteArray(model.size).also(copied::get))
        } finally { file.delete() }
    }

    @Test fun invalidExtentsCannotMapOutsideModelAndUseSafeFallback() {
        val file = File.createTempFile("model-extent", ".bin")
        try {
            file.writeBytes(ByteArray(20))
            for ((offset, length) in listOf(-1L to 1L, 0L to 0L, 15L to 6L, Long.MAX_VALUE to 1L, 0L to Long.MAX_VALUE)) {
                val copied = ModelBuffers.load(
                    { file.inputStream().use { ModelBuffers.map(it.channel, offset, length) } },
                    { ByteArrayInputStream(byteArrayOf(1, 2, 3)) },
                )
                assertArrayEquals(byteArrayOf(1,2,3), ByteArray(3).also(copied::get))
            }
        } finally { file.delete() }
    }

    @Test fun bundledModelMappingAndFallbackAreExactlyTheSameBytes() {
        val model = listOf(File("app/src/main/assets/what_is_in_it.tflite"), File("src/main/assets/what_is_in_it.tflite")).first { it.isFile }
        val mapped = ModelBuffers.load({ model.inputStream().use { ModelBuffers.map(it.channel, 0, model.length()) } }, { error("unexpected copy") })
        val copied = ModelBuffers.load({ throw IOException("forced fallback") }, { model.inputStream() })
        assertEquals(model.length(), mapped.remaining().toLong())
        assertEquals(mapped, copied)
    }
}
