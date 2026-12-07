package com.dawidpawliczek.matching.adapter

import com.dawidpawliczek.engine.ports.CommandLog
import java.lang.System.Logger.Level
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.function.Consumer

class FileCommandLog(
    dir: Path,
) : CommandLog {
    private val log = System.getLogger(FileCommandLog::class.java.name)
    private val path = Files.createDirectories(dir).resolve("journal.bin")
    private val channel: FileChannel =
        FileChannel.open(
            path,
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
            StandardOpenOption.APPEND,
        )

    @Synchronized
    override fun append(
        position: Long,
        payload: ByteArray,
    ) {
        val frame = frame(payload)
        while (frame.hasRemaining()) channel.write(frame)
    }

    @Synchronized
    override fun sync() {
        channel.force(false)
    }

    @Synchronized
    override fun replay(
        from: Long,
        handler: Consumer<ByteArray>,
    ): Long {
        var position = 0L
        val end = readFrames(path) { if (position++ >= from) handler.accept(it) }
        val size = Files.size(path)
        if (end < size) {
            log.log(Level.WARNING, "journal $path has a torn tail: cutting ${size - end} bytes at offset $end")
            truncateTo(path, end)
        }
        return position
    }

    override fun discardBefore(position: Long) { }

    override fun close() = channel.close()
}
