package com.dawidpawliczek.matching.adapter

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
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

    private fun open(syncMode: SyncMode = SyncMode.BATCH) = FileCommandSegmentedLog(dir, maxSegmentBytes = 3 * FRAME, syncMode = syncMode)

    private fun payload(position: Int): ByteArray = ByteArray(16) { (position + it).toByte() }

    private fun segments(): List<Path> = dir.listDirectoryEntries("*.log").sorted()

    private fun write(positions: IntRange) {
        val log = open()
        positions.forEach { log.append(it.toLong(), payload(it)) }
        log.sync()
        log.close()
    }

    private data class Replayed(
        val entries: List<List<Byte>>,
        val end: Long,
    )

    private fun replay(from: Long = 0): Replayed {
        val log = open()
        val entries = mutableListOf<List<Byte>>()
        try {
            val end = log.replay(from) { entries.add(it.toList()) }
            return Replayed(entries, end)
        } finally {
            log.close()
        }
    }

    private fun payloads(positions: IntRange) = positions.map { payload(it).toList() }

    private fun corrupt(
        segment: Path,
        offset: Long,
    ) {
        FileChannel.open(segment, StandardOpenOption.WRITE).use { it.write(ByteBuffer.wrap(byteArrayOf(-1)), offset) }
    }

    private fun truncate(
        segment: Path,
        size: Long,
    ) {
        FileChannel.open(segment, StandardOpenOption.WRITE).use { it.truncate(size) }
    }

    @Test
    fun appendAndReplayRoundTrip() {
        write(0..1)

        assertEquals(Replayed(payloads(0..1), 2), replay())
        assertEquals(1, segments().size)
    }

    @ParameterizedTest
    @EnumSource(SyncMode::class)
    fun everySyncModeWritesAJournalThatReplaysInFull(syncMode: SyncMode) {
        val log = open(syncMode)
        (0..6).forEach { log.append(it.toLong(), payload(it)) }
        log.sync()
        log.close()

        assertEquals(Replayed(payloads(0..6), 7), replay())
        assertEquals(3, segments().size)
    }

    @Test
    fun noSegmentExistsBeforeTheFirstAppend() {
        val log = open()
        log.sync()
        val end = log.replay(0) { }
        log.close()

        assertEquals(0, end)
        assertEquals(emptyList<Path>(), segments())
    }

    @Test
    fun aSegmentIsNamedAfterThePositionOfItsFirstRecord() {
        write(0..6)

        assertEquals(
            listOf("00000000000000000000.log", "00000000000000000003.log", "00000000000000000006.log"),
            segments().map { it.name },
        )
        assertEquals(listOf(3 * FRAME, 3 * FRAME, FRAME), segments().map { Files.size(it) })
    }

    @Test
    fun replayReadsEverySegmentInOrder() {
        write(0..6)

        assertEquals(Replayed(payloads(0..6), 7), replay())
    }

    @Test
    fun replayFromTheMiddleOfASegment() {
        write(0..6)

        assertEquals(Replayed(payloads(4..6), 7), replay(from = 4))
    }

    @Test
    fun replayFromASegmentBoundary() {
        write(0..6)

        assertEquals(Replayed(payloads(3..6), 7), replay(from = 3))
    }

    @Test
    fun replayFromTheEndGivesNothing() {
        write(0..6)

        assertEquals(Replayed(emptyList(), 7), replay(from = 7))
    }

    @Test
    fun replayFromDoesNotReadTheSegmentsBeforeIt() {
        write(0..6)
        corrupt(segments().first(), FRAME + 8)

        assertEquals(Replayed(payloads(3..6), 7), replay(from = 3))
    }

    @Test
    fun reopenAppendsToTheLastSegment() {
        write(0..3)

        write(4..4)

        assertEquals(2, segments().size)
        assertEquals(2 * FRAME, Files.size(segments().last()))
        assertEquals(Replayed(payloads(0..4), 5), replay())
    }

    @Test
    fun appendAfterATornTailInTheLastSegmentSurvivesTheNextReplay() {
        write(0..4)
        truncate(segments().last(), FRAME + 5)

        val log = open()
        val end = log.replay(0) { }
        log.append(end, payload(9))
        log.sync()
        log.close()

        assertEquals(Replayed(payloads(0..3) + listOf(payload(9).toList()), 5), replay())
    }

    @Test
    fun replayReturnsTheEndAfterCuttingATornTail() {
        write(0..4)
        truncate(segments().last(), FRAME + 5)

        assertEquals(Replayed(payloads(0..3), 4), replay())
        assertEquals(FRAME, Files.size(segments().last()))
    }

    @Test
    fun aZeroFilledTailInTheLastSegmentIsNotReplayed() {
        write(0..3)
        Files.write(segments().last(), ByteArray(64), StandardOpenOption.APPEND)

        assertEquals(Replayed(payloads(0..3), 4), replay())
        assertEquals(FRAME, Files.size(segments().last()))
    }

    @Test
    fun aCorruptFrameInAnEarlierSegmentStopsReplay() {
        write(0..3)
        val first = segments().first()
        corrupt(first, FRAME + 8)
        val damaged = Files.readAllBytes(first).toList()

        assertThrows(IllegalStateException::class.java) { replay() }
        assertEquals(damaged, Files.readAllBytes(first).toList())
    }

    @Test
    fun aTornTailInAnEarlierSegmentStopsReplay() {
        write(0..3)
        val first = segments().first()
        truncate(first, 2 * FRAME + 5)

        assertThrows(IllegalStateException::class.java) { replay() }
        assertEquals(2 * FRAME + 5, Files.size(first))
    }

    @Test
    fun aMissingFirstSegmentStopsReplay() {
        write(0..6)
        Files.delete(segments().first())

        assertThrows(IllegalStateException::class.java) { replay() }
    }

    @Test
    fun aMissingMiddleSegmentStopsReplay() {
        write(0..6)
        Files.delete(segments()[1])

        assertThrows(IllegalStateException::class.java) { replay() }
    }

    private fun discardBefore(position: Long) {
        val log = open()
        log.discardBefore(position)
        log.close()
    }

    @Test
    fun discardBeforeRemovesTheSegmentsThatEndBeforeIt() {
        write(0..6)

        discardBefore(4)

        assertEquals(listOf("00000000000000000003.log", "00000000000000000006.log"), segments().map { it.name })
    }

    @Test
    fun discardBeforeASegmentBoundaryKeepsThatSegment() {
        write(0..6)

        discardBefore(3)

        assertEquals(listOf("00000000000000000003.log", "00000000000000000006.log"), segments().map { it.name })
    }

    @Test
    fun discardBeforeNeverRemovesTheLastSegment() {
        write(0..6)

        val log = open()
        log.discardBefore(100)
        log.append(7, payload(7))
        log.sync()
        log.close()

        assertEquals(listOf("00000000000000000006.log"), segments().map { it.name })
        assertEquals(Replayed(payloads(6..7), 8), replay(from = 6))
    }

    @Test
    fun discardBeforeTheJournalStartRemovesNothing() {
        write(0..6)

        discardBefore(0)

        assertEquals(3, segments().size)
        assertEquals(Replayed(payloads(0..6), 7), replay())
    }

    @Test
    fun replayAfterDiscardStartsFromTheSnapshotPosition() {
        write(0..6)

        discardBefore(4)

        assertEquals(Replayed(payloads(4..6), 7), replay(from = 4))
        assertThrows(IllegalStateException::class.java) { replay() }
    }

    companion object {
        private const val FRAME = 8L + 16L
    }
}
