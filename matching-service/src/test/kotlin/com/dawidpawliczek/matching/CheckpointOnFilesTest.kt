package com.dawidpawliczek.matching

import com.dawidpawliczek.contracts.Asset
import com.dawidpawliczek.contracts.SelfTradePrevention
import com.dawidpawliczek.contracts.Side
import com.dawidpawliczek.contracts.command.Command
import com.dawidpawliczek.contracts.command.DepositCommand
import com.dawidpawliczek.contracts.command.PlaceOrderCommand
import com.dawidpawliczek.engine.application.OrderService
import com.dawidpawliczek.engine.ports.EngineOutput
import com.dawidpawliczek.engine.wire.SnapshotCodec
import com.dawidpawliczek.matching.adapter.FileCommandSegmentedLog
import com.dawidpawliczek.matching.adapter.FileSnapshotStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.nameWithoutExtension

class CheckpointOnFilesTest {
    @TempDir
    lateinit var dir: Path

    // The engine on the adapters the service uses, with an output that drops every fact.
    private class Run(
        dir: Path,
    ) {
        private val journal = FileCommandSegmentedLog(dir.resolve("journal"), maxSegmentBytes = 200)
        private val snapshots = FileSnapshotStore(dir.resolve("snapshots"))
        private val service = OrderService(journal, EngineOutput { _, _ -> }, snapshots) { 42 }

        fun submit(
            commands: List<Command>,
            firstOffset: Long,
        ) {
            commands.forEachIndexed { index, command -> service.submit(command, firstOffset + index).join() }
        }

        fun checkpoint(): ByteArray {
            service.requestCheckpoint().join()
            return snapshots.load().get()
        }

        fun close() {
            service.close()
            journal.close()
        }
    }

    private fun segmentStarts(root: Path): List<Long> =
        root
            .resolve("journal")
            .listDirectoryEntries("*.log")
            .map { it.nameWithoutExtension.toLong() }
            .sorted()

    // User 1 sells and user 2 buys. Every third buy crosses a sell, the others rest.
    private fun commands(): List<Command> =
        listOf<Command>(
            DepositCommand(1, 1, Asset.BASE, 1_000_000),
            DepositCommand(2, 1, Asset.QUOTE, 1_000_000),
        ) +
            (1L..14L).flatMap {
                listOf(
                    PlaceOrderCommand(1, it, Side.SELL, 100 + it, false, 5, SelfTradePrevention.CANCEL_MAKER),
                    PlaceOrderCommand(2, it, Side.BUY, if (it % 3 == 0L) 100 + it else 90 + it, false, 3, SelfTradePrevention.CANCEL_MAKER),
                )
            }

    // A checkpoint deletes journal segments, and a restart on what is left rebuilds the same state.
    @Test
    fun stateSurvivesACheckpointADiscardAndARestart() {
        val commands = commands()
        val before = commands.take(20)
        val after = commands.drop(20)

        // given: twenty commands over several segments, a checkpoint, then ten more commands
        val first = Run(dir.resolve("checkpointed"))
        first.submit(before, firstOffset = 0)
        val covered = SnapshotCodec.decode(first.checkpoint()).walPosition()
        first.submit(after, firstOffset = 20)
        first.close()
        val starts = segmentStarts(dir.resolve("checkpointed"))

        // when: a second run starts on the same directory and takes a checkpoint
        val second = Run(dir.resolve("checkpointed"))
        val recovered = second.checkpoint()
        second.close()

        // then: the first run left a journal that no longer starts at position 0
        // and still holds the snapshot's position
        assertEquals(20, covered)
        assertTrue(starts.first() in 1..covered, "the journal starts at ${starts.first()}")

        // and: the state equals that of a run that took every command with no checkpoint in between.
        // Equal states give equal snapshot bytes.
        val reference = Run(dir.resolve("reference"))
        reference.submit(commands, firstOffset = 0)
        val expected = reference.checkpoint()
        reference.close()
        assertEquals(expected.toList(), recovered.toList())
    }
}
