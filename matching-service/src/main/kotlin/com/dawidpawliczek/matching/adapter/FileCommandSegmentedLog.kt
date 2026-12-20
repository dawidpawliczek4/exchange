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
    private val syncMode: SyncMode = SyncMode.BATCH,
) : CommandLog {
    private val log = System.getLogger(FileCommandSegmentedLog::class.java.name)

    init {
        dir.createDirectories()
    }

    private var channel: FileChannel? = segments().lastOrNull()?.let { open(it) }

    @Synchronized
    override fun append(
        position: Long,
        payload: ByteArray,
    ) {
        val frame = frame(payload)
        val current = channel
        val target = if (current == null || current.size() >= maxSegmentBytes) roll(position) else current
        while (frame.hasRemaining()) target.write(frame)
        if (syncMode == SyncMode.RECORD) {
            target.force(false)
        }
    }

    @Synchronized
    override fun sync() {
        if (syncMode == SyncMode.BATCH) {
            channel?.force(false)
        }
    }

    @Synchronized
    override fun replay(
        from: Long,
        handler: Consumer<ByteArray>,
    ): Long {
        val segments = segments()
        if (segments.isEmpty()) return 0
        check(start(segments.first()) <= from) {
            "journal starts at position ${start(segments.first())}, replay was asked from $from"
        }

        val first = holding(segments, from)
        var position = 0L
        segments.forEachIndexed { index, segment ->
            if (index < first) return@forEachIndexed
            val last = index == segments.lastIndex

            position = start(segment)
            val end = readFrames(segment) { if (position++ >= from) handler.accept(it) }
            val size = Files.size(segment)
            if (last) {
                if (end < size) {
                    log.log(Level.WARNING, "journal segment $segment has a torn tail: cutting ${size - end} bytes at offset $end")
                    truncateTo(segment, end)
                }
            } else {
                check(end == size) { "journal segment $segment is damaged at offset $end and is not the last segment" }
                check(position == start(segments[index + 1])) {
                    "journal segment $segment ends at position $position, the next one starts at ${start(segments[index + 1])}"
                }
            }
        }
        return position
    }

    @Synchronized
    override fun discardBefore(position: Long) {
        val segments = segments()
        val covered = segments.take(maxOf(holding(segments, position), 0))
        covered.forEach { Files.delete(it) }
        if (covered.isNotEmpty()) {
            log.log(Level.INFO, "discarded ${covered.size} journal segments before position $position")
        }
    }

    @Synchronized
    override fun close() {
        channel?.close()
    }

    private fun roll(position: Long): FileChannel {
        val previous = segments().lastOrNull()
        check(previous == null || start(previous) < position) {
            "journal segment $previous does not start before position $position"
        }
        channel?.let {
            if (syncMode != SyncMode.NONE) {
                it.force(false)
            }
            it.close()
        }
        val next = open(dir.resolve(fileName(position)))
        FileChannel.open(dir, StandardOpenOption.READ).use {
            if (syncMode != SyncMode.NONE) {
                it.force(true)
            }
        }
        channel = next
        return next
    }

    private fun segments(): List<Path> = dir.listDirectoryEntries("*.log").filter { it.isRegularFile() }.sorted()

    private fun holding(
        segments: List<Path>,
        position: Long,
    ): Int = segments.indexOfLast { start(it) <= position }

    private fun start(segment: Path): Long = segment.nameWithoutExtension.toLong()

    private fun fileName(position: Long): String = position.toString().padStart(20, '0') + ".log"

    private fun open(path: Path): FileChannel =
        FileChannel.open(
            path,
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
            StandardOpenOption.APPEND,
        )
}
