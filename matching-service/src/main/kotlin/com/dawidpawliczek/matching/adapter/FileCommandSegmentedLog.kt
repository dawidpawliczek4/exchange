package com.dawidpawliczek.matching.adapter

import com.dawidpawliczek.engine.ports.CommandLog
import java.lang.System.Logger.Level
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.function.Consumer
import kotlin.io.path.createDirectories
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.nameWithoutExtension

class FileCommandSegmentedLog(
    private val dir: Path,
    private val maxSegmentBytes: Long = 64L * 1024 * 1024,
) : CommandLog {
    private val log = System.getLogger(FileCommandSegmentedLog::class.java.name)

    init {
        dir.createDirectories()
    }

    private var channel: FileChannel = open(segments().lastOrNull() ?: dir.resolve(fileName(0)))

    @Synchronized
    override fun append(payload: ByteArray) {
        val frame = frame(payload)
        while (frame.hasRemaining()) channel.write(frame)

        if (channel.size() > maxSegmentBytes) {
            sync()
            close()
            channel = open(dir.resolve(fileName(segments().last().nameWithoutExtension.toLong() + 1)))
        }
    }

    @Synchronized
    override fun sync() {
        channel.force(false)
    }

    @Synchronized
    override fun replay(handler: Consumer<ByteArray>) {
        val segments = segments()
        segments.forEachIndexed { index, segment ->
            val end = readFrames(segment, handler)
            val size = Files.size(segment)
            if (end == size) return@forEachIndexed
            check(index == segments.lastIndex) {
                "journal segment $segment is damaged at offset $end and is not the last segment"
            }
            log.log(Level.WARNING, "journal segment $segment has a torn tail: cutting ${size - end} bytes at offset $end")
            truncateTo(segment, end)
        }
    }

    override fun close() = channel.close()

    private fun segments(): List<Path> = dir.listDirectoryEntries("*.log").filter { it.isRegularFile() }.sorted()

    private fun fileName(n: Long): String = n.toString().padStart(20, '0') + ".log"

    private fun open(path: Path): FileChannel =
        FileChannel.open(
            path,
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
            StandardOpenOption.APPEND,
        )
}
