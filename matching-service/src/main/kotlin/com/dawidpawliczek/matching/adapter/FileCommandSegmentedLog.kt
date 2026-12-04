package com.dawidpawliczek.matching.adapter

import com.dawidpawliczek.engine.ports.CommandLog
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.function.Consumer
import java.util.zip.CRC32
import kotlin.io.path.createDirectories
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.nameWithoutExtension

class FileCommandSegmentedLog(
    private val dir: Path = Path.of(""),
) : CommandLog {
    init {
        dir.createDirectories()
    }

    companion object {
        private const val MAX_SEGMENT_SIZE = 64L * 1024 * 1024
    }

    fun fileName(n: Long): String = n.toString().padStart(20, '0') + ".log"

    fun next() =
        dir
            .listDirectoryEntries("*.log")
            .maxOfOrNull { it.nameWithoutExtension.toLong() }
            ?.plus(1) ?: 0L

    private var channel: FileChannel =
        run {
            val path =
                dir
                    .listDirectoryEntries("*.log")
                    .filter { it.isRegularFile() }
                    .maxOrNull() ?: dir.resolve(fileName(next()))

            FileChannel.open(
                path,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                StandardOpenOption.APPEND,
            )
        }

    @Synchronized
    override fun append(payload: ByteArray) {
        val frame = ByteBuffer.allocate(4 + 4 + payload.size)
        frame.putInt(payload.size)
        frame.putInt(crc(payload))
        frame.put(payload)
        frame.flip()

        while (frame.hasRemaining()) channel.write(frame)

        if (channel.size() > MAX_SEGMENT_SIZE) {
            sync()
            close()
            channel =
                FileChannel.open(
                    dir.resolve(fileName(next())),
                    StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE,
                    StandardOpenOption.APPEND,
                )
        }
    }

    @Synchronized
    override fun sync() {
        channel.force(false)
    }

    override fun replay(handler: Consumer<ByteArray>) {
        dir
            .listDirectoryEntries()
            .filter { it.isRegularFile() }
            .sorted()
            .forEach {
                FileChannel.open(it, StandardOpenOption.READ).use { ch ->
                    val header = ByteBuffer.allocate(8)
                    while (true) {
                        header.clear()
                        if (!ch.readFully(header)) break

                        header.flip()
                        val length = header.getInt()
                        val expectedCrc = header.getInt()

                        val payloadBuf = ByteBuffer.allocate(length)
                        if (!ch.readFully(payloadBuf)) break

                        val payload = payloadBuf.array()
                        if (crc(payload) != expectedCrc) break

                        handler.accept(payload)
                    }
                }
            }
    }

    override fun close() = channel.close()

    private fun crc(data: ByteArray): Int {
        val crc = CRC32()
        crc.update(data)
        return crc.value.toInt()
    }

    private fun FileChannel.readFully(buf: ByteBuffer): Boolean {
        while (buf.hasRemaining()) {
            if (read(buf) == -1) return false
        }
        return true
    }
}
