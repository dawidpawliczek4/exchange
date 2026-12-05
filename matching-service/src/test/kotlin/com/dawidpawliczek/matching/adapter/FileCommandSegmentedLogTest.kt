package com.dawidpawliczek.matching.adapter

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

class FileCommandSegmentedLogTest {
    @TempDir
    lateinit var dir: Path

    private fun open() = FileCommandSegmentedLog(dir, maxSegmentBytes = 2 * FRAME)

    private fun payload(seed: Int): ByteArray = ByteArray(16) { (seed + it).toByte() }

    private fun segments(): List<Path> = dir.listDirectoryEntries("*.log").sorted()

    private fun write(seeds: IntRange) {
        val log = open()
        seeds.forEach { log.append(payload(it)) }
        log.sync()
        log.close()
    }

    private fun replayAll(): List<List<Byte>> {
        val log = open()
        val entries = mutableListOf<List<Byte>>()
        try {
            log.replay { entries.add(it.toList()) }
        } finally {
            log.close()
        }
        return entries
    }

    private fun replayThenAppend(seed: Int) {
        val log = open()
        log.replay { }
        log.append(payload(seed))
        log.sync()
        log.close()
    }

    private fun payloads(vararg seeds: Int) = seeds.map { payload(it).toList() }

    @Test
    fun appendAndReplayRoundTrip() {
        write(1..2)

        assertEquals(payloads(1, 2), replayAll())
        assertEquals(1, segments().size)
    }

    @Test
    fun rollsToANewSegmentPastTheSizeLimit() {
        write(1..7)

        assertEquals(
            listOf("00000000000000000000.log", "00000000000000000001.log", "00000000000000000002.log"),
            segments().map { it.name },
        )
        assertEquals(listOf(3 * FRAME, 3 * FRAME, FRAME), segments().map { Files.size(it) })
    }

    @Test
    fun replayReadsEverySegmentInOrder() {
        write(1..7)

        assertEquals(payloads(1, 2, 3, 4, 5, 6, 7), replayAll())
    }

    @Test
    fun reopenAppendsToTheLastSegment() {
        write(1..4)

        write(5..5)

        assertEquals(2, segments().size)
        assertEquals(2 * FRAME, Files.size(segments().last()))
        assertEquals(payloads(1, 2, 3, 4, 5), replayAll())
    }

    @Test
    fun appendAfterATornTailInTheLastSegmentSurvivesTheNextReplay() {
        write(1..5)
        FileChannel.open(segments().last(), StandardOpenOption.WRITE).use { it.truncate(FRAME + 5) }

        replayThenAppend(9)

        assertEquals(payloads(1, 2, 3, 4, 9), replayAll())
    }

    @Test
    fun aZeroFilledTailInTheLastSegmentIsNotReplayed() {
        write(1..4)
        Files.write(segments().last(), ByteArray(64), StandardOpenOption.APPEND)

        assertEquals(payloads(1, 2, 3, 4), replayAll())
        assertEquals(FRAME, Files.size(segments().last()))
    }

    @Test
    fun aCorruptFrameInAnEarlierSegmentStopsReplay() {
        write(1..4)
        val first = segments().first()
        FileChannel.open(first, StandardOpenOption.WRITE).use { ch ->
            ch.write(ByteBuffer.wrap(byteArrayOf(-1)), FRAME + 8)
        }
        val damaged = Files.readAllBytes(first).toList()

        assertThrows(IllegalStateException::class.java) { replayAll() }
        assertEquals(damaged, Files.readAllBytes(first).toList())
    }

    @Test
    fun aTornTailInAnEarlierSegmentStopsReplay() {
        write(1..4)
        val first = segments().first()
        FileChannel.open(first, StandardOpenOption.WRITE).use { it.truncate(2 * FRAME + 5) }

        assertThrows(IllegalStateException::class.java) { replayAll() }
        assertEquals(2 * FRAME + 5, Files.size(first))
    }

    companion object {
        private const val FRAME = 8L + 16L
    }
}
