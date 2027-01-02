package com.bcam.app

import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** Use the APK's uncompressed model directly. The stream path supports repackaged assets. */
internal object ModelBuffers {
    fun map(channel: FileChannel, offset: Long, length: Long): ByteBuffer {
        if (offset < 0L || length <= 0L || length > Int.MAX_VALUE ||
            offset > channel.size() || length > channel.size() - offset)
            throw IOException("Invalid model asset extent")
        return channel.map(FileChannel.MapMode.READ_ONLY, offset, length).order(ByteOrder.nativeOrder())
    }

    fun load(mapped: () -> ByteBuffer, stream: () -> InputStream, onMode: (String, Int) -> Unit = { _, _ -> }): ByteBuffer {
        val buffer = try {
            mapped().also { onMode("mapped", it.remaining()) }
        } catch (_: IOException) {
            // Keep working with compressed models or filesystems that cannot map the asset.
            val bytes = stream().use { it.readBytes() }
            ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
                .apply { put(bytes); rewind() }.also { onMode("copied", it.remaining()) }
        }
        return buffer
    }
}
