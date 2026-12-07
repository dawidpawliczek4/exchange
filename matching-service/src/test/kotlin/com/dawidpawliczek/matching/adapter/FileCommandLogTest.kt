package com.dawidpawliczek.matching.adapter

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

class FileCommandLogTest {
    @TempDir
    lateinit var dir: Path

    private fun journal(): Path = dir.resolve("journal.bin")

    private fun payload(seed: Int): ByteArray = ByteArray(16) { (seed + it).toByte() }

    private fun replayAll(): List<ByteArray> {
        val log = FileCommandLog(dir)
        val entries = mutableListOf<ByteArray>()
        log.replay(0) { entries.add(it) }
        log.close()
        return entries
    }

    @Test
    fun appendAndReplayRoundTrip() {
        val log = FileCommandLog(dir)
        val payloads = listOf(payload(0), payload(50), payload(100))
        payloads.forEachIndexed { index, it -> log.append(index.toLong(), it) }
        log.sync()
        log.close()

        val replayed = replayAll()
        assertEquals(3, replayed.size)
        payloads.zip(replayed).forEach { (expected, actual) -> assertEquals(expected.toList(), actual.toList()) }
    }

    @Test
    fun replayStopsAtCorruptedFrame() {
        val log = FileCommandLog(dir)
        repeat(3) { log.append(it.toLong(), payload(it * 50)) }
        log.sync()
        log.close()

        val frameSize = 8L + 16L
        val thirdPayloadStart = 2 * frameSize + 8
        FileChannel.open(journal(), StandardOpenOption.WRITE).use { ch ->
            ch.write(ByteBuffer.wrap(byteArrayOf(-1)), thirdPayloadStart)
        }

        val replayed = replayAll()
        assertEquals(2, replayed.size)
        assertEquals(payload(0).toList(), replayed[0].toList())
        assertEquals(payload(50).toList(), replayed[1].toList())
    }

    @Test
    fun replayStopsAtTruncatedTail() {
        val log = FileCommandLog(dir)
        repeat(3) { log.append(it.toLong(), payload(it * 50)) }
        log.sync()
        log.close()

        val frameSize = 8L + 16L
        FileChannel.open(journal(), StandardOpenOption.WRITE).use { ch ->
            ch.truncate(2 * frameSize + 5)
        }

        val replayed = replayAll()
        assertEquals(2, replayed.size)
    }

    @Test
    fun syncCloseReopenReplays() {
        val log = FileCommandLog(dir)
        repeat(3) { log.append(it.toLong(), payload(it * 50)) }
        log.sync()
        log.close()

        val reopened = FileCommandLog(dir)
        reopened.append(3, payload(200))
        reopened.sync()
        reopened.close()

        val replayed = replayAll()
        assertEquals(4, replayed.size)
        assertEquals(payload(200).toList(), replayed[3].toList())
        assertEquals(4L * (8 + 16), Files.size(journal()))
    }

    private fun threeRecords() {
        val log = FileCommandLog(dir)
        repeat(3) { log.append(it.toLong(), payload(it * 50)) }
        log.sync()
        log.close()
    }

    private fun replayThenAppend(seed: Int) {
        val log = FileCommandLog(dir)
        val end = log.replay(0) { }
        log.append(end, payload(seed))
        log.sync()
        log.close()
    }

    @Test
    fun appendAfterATornTailSurvivesTheNextReplay() {
        threeRecords()
        FileChannel.open(journal(), StandardOpenOption.WRITE).use { it.truncate(2 * FRAME + 5) }

        replayThenAppend(200)

        assertEquals(
            listOf(payload(0), payload(50), payload(200)).map { it.toList() },
            replayAll().map { it.toList() },
        )
    }

    @Test
    fun appendAfterACorruptLastFrameSurvivesTheNextReplay() {
        threeRecords()
        FileChannel.open(journal(), StandardOpenOption.WRITE).use { ch ->
            ch.write(ByteBuffer.wrap(byteArrayOf(-1)), 2 * FRAME + 8)
        }

        replayThenAppend(200)

        assertEquals(
            listOf(payload(0), payload(50), payload(200)).map { it.toList() },
            replayAll().map { it.toList() },
        )
    }

    @Test
    fun replayCutsTheFileToTheLastGoodFrame() {
        threeRecords()
        FileChannel.open(journal(), StandardOpenOption.WRITE).use { it.truncate(2 * FRAME + 5) }

        assertEquals(2, replayAll().size)
        assertEquals(2 * FRAME, Files.size(journal()))
    }

    @Test
    fun aZeroFilledTailIsNotReplayed() {
        threeRecords()
        Files.write(journal(), ByteArray(64), StandardOpenOption.APPEND)

        assertEquals(3, replayAll().size)
        assertEquals(3 * FRAME, Files.size(journal()))
    }

    @Test
    fun aLengthPastTheEndOfTheFileIsATornTail() {
        threeRecords()
        val header =
            ByteBuffer
                .allocate(8)
                .putInt(Int.MAX_VALUE)
                .putInt(0)
                .array()
        Files.write(journal(), header, StandardOpenOption.APPEND)

        assertEquals(3, replayAll().size)
        assertEquals(3 * FRAME, Files.size(journal()))
    }

    @Test
    fun replayFromSkipsTheRecordsBeforeIt() {
        threeRecords()

        val log = FileCommandLog(dir)
        val entries = mutableListOf<List<Byte>>()
        val end = log.replay(2) { entries.add(it.toList()) }
        log.close()

        assertEquals(listOf(payload(100).toList()), entries)
        assertEquals(3, end)
    }

    companion object {
        private const val FRAME = 8L + 16L
    }
}
