package com.dawidpawliczek.matching.adapter

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.function.Consumer
import java.util.zip.CRC32

private const val HEADER_BYTES = 8

internal fun frame(payload: ByteArray): ByteBuffer {
    require(payload.isNotEmpty()) { "a journal record cannot be empty" }
    val frame = ByteBuffer.allocate(HEADER_BYTES + payload.size)
    frame.putInt(payload.size)
    frame.putInt(crc(payload))
    frame.put(payload)
    frame.flip()
    return frame
}

internal fun readFrames(
    path: Path,
    handler: Consumer<ByteArray>,
): Long =
    FileChannel.open(path, StandardOpenOption.READ).use { channel ->
        val size = channel.size()
        val header = ByteBuffer.allocate(HEADER_BYTES)
        var end = 0L
        while (size - end >= HEADER_BYTES) {
            header.clear()
            if (!channel.readFully(header)) break
            header.flip()
            val length = header.getInt()
            val expectedCrc = header.getInt()
            if (length <= 0 || length > size - end - HEADER_BYTES) break

            val payload = ByteBuffer.allocate(length)
            if (!channel.readFully(payload)) break
            if (crc(payload.array()) != expectedCrc) break

            handler.accept(payload.array())
            end += HEADER_BYTES + length
        }
        end
    }

internal fun truncateTo(
    path: Path,
    offset: Long,
) {
    FileChannel.open(path, StandardOpenOption.WRITE).use { channel ->
        channel.truncate(offset)
        channel.force(true)
    }
}

private fun crc(data: ByteArray): Int {
    val crc = CRC32()
    crc.update(data)
    return crc.value.toInt()
}

private fun FileChannel.readFully(buffer: ByteBuffer): Boolean {
    while (buffer.hasRemaining()) {
        if (read(buffer) == -1) return false
    }
    return true
}
