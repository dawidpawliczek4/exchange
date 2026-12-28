package com.dawidpawliczek.matching

import com.dawidpawliczek.contracts.SelfTradePrevention
import com.dawidpawliczek.contracts.Side
import com.dawidpawliczek.contracts.Topics
import com.dawidpawliczek.contracts.command.CancelOrderCommand
import com.dawidpawliczek.contracts.command.Command
import com.dawidpawliczek.contracts.command.PlaceOrderCommand
import com.dawidpawliczek.contracts.event.AccountEvent
import com.dawidpawliczek.contracts.event.MarketEvent
import com.dawidpawliczek.contracts.event.OrderAdded
import com.dawidpawliczek.contracts.event.TradeEvent
import com.dawidpawliczek.engine.application.OrderService
import com.dawidpawliczek.engine.fact.Fact
import com.dawidpawliczek.engine.ports.CommandLog
import com.dawidpawliczek.engine.ports.EngineOutput
import com.dawidpawliczek.matching.adapter.FeedTranslator
import com.dawidpawliczek.matching.adapter.FileCommandSegmentedLog
import com.dawidpawliczek.matching.adapter.FileSnapshotStore
import org.apache.kafka.clients.admin.AlterConfigOp
import org.apache.kafka.clients.admin.ConfigEntry
import org.apache.kafka.clients.consumer.OffsetAndMetadata
import org.apache.kafka.common.config.ConfigResource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Duration

class MatchingRunnerCrashRecoveryTest : MatchingRunnerTestBase() {
    // What a run publishes for seeds(), sell(100, 5), buy(100, 5), the start of both crash tests.
    // Market feed: the sell resting, then the trade.
    private val firstRunMarketEvents = 2

    // Account feed: 2 per deposit, 2 for the resting sell, 7 for the crossing buy.
    private val firstRunAccountEvents = 2 * 2 + 2 + 7

    // Simulates a commit that never reached Kafka: the consumer group is back at the first command.
    private fun loseTheOffsetCommit() {
        admin().use {
            it
                .alterConsumerGroupOffsets("matching", mapOf(commandsPartition to OffsetAndMetadata(0)))
                .all()
                .get()
        }
    }

    // Opens the journal the service writes, with the adapter the service uses.
    private fun openJournal(): CommandLog = FileCommandSegmentedLog(dir.resolve("journal"))

    private data class LostEvents(
        val market: List<MarketEvent>,
        val account: List<AccountEvent>,
    )

    // Simulates a service that journals the commands and dies before its producer flushes.
    // The commands reach Kafka and the journal; their events are recorded here and never sent.
    // It must follow the first run described at firstRunMarketEvents. With checkpointFirst the
    // simulated service stores a snapshot before it takes the commands.
    private fun crashBeforeEventPublish(
        vararg commands: Command,
        checkpointFirst: Boolean = false,
    ): LostEvents {
        val offsets = produceCommands(*commands)
        val lostMarket = mutableListOf<MarketEvent>()
        val lostAccount = mutableListOf<AccountEvent>()
        // The translator drops what the first run published, so only the new events are recorded.
        val translator = FeedTranslator(firstRunMarketEvents.toLong(), firstRunAccountEvents.toLong())
        val recording =
            object : EngineOutput {
                override fun emit(
                    timestamp: Long,
                    facts: List<Fact>,
                ) {
                    val translated = translator.translate(timestamp, facts)
                    lostMarket.addAll(translated.market)
                    lostAccount.addAll(translated.account)
                }

                override fun checkpoint(): ByteArray = translator.snapshotState()
            }
        val journal = openJournal()
        val service = OrderService(journal, recording, FileSnapshotStore(dir.resolve("snapshots")))
        if (checkpointFirst) service.requestCheckpoint().join()
        commands.zip(offsets).forEach { (command, offset) -> service.submit(command, offset).join() }
        service.close()
        journal.close()
        return LostEvents(lostMarket, lostAccount)
    }

    // A lost offset commit makes Kafka redeliver commands, and no redelivered command trades twice.
    @Test
    fun crashBetweenEventPublishAndOffsetCommit() {
        // given: two deposits and three orders at offsets 0..4, journaled by a first run
        createTopics()
        produceCommands(*seeds(), sell(100, 5), sell(101, 5), buy(100, 5))
        withRunner { runner ->
            awaitUntil("first run journaled offset 4") { runner.lastSourceOffset() == 4L }
        }

        // when: the commit is lost and a second run starts on the same journal
        loseTheOffsetCommit()
        withRunner { runner ->
            // one more order, at offset 5, shows the second run still takes new commands
            produceCommands(buy(101, 5))
            awaitCommitted(6)
            assertEquals(5L, runner.lastSourceOffset())
        }

        // then: each cross traded once. Order ids count from 0 in acceptance order:
        // the sells are 0 and 1, the first run's buy is 2, the second run's buy is 3.
        assertEquals(
            listOf(
                Fill(0, 2, Side.BUY, 100, 5),
                Fill(1, 3, Side.BUY, 101, 5),
            ),
            readAllTrades(),
        )
    }

    // Events a crash loses between the journal sync and the producer flush are published
    // after the restart: once, in order, identical to what the crashed run produced.
    @Test
    fun crashBetweenJournalSyncAndEventPublish() {
        // given: a first run that journals and publishes two deposits and one cross, offsets 0..3
        createTopics()
        produceCommands(*seeds(), sell(100, 5), buy(100, 5))
        withRunner { awaitCommitted(4) }

        // when: a second cross and an order from unfunded user 3 are journaled at offsets 4..6
        // and the service dies before publishing their events
        val broke = PlaceOrderCommand(3, 1, Side.BUY, 100, false, 1, SelfTradePrevention.CANCEL_MAKER)
        val lost = crashBeforeEventPublish(sell(101, 5), buy(101, 5), broke)
        assertEquals(2, lost.market.size)
        assertEquals(10, lost.account.size)
        assertEquals(listOf(Fill(0, 1, Side.BUY, 100, 5)), readAllTrades())

        // and: the service restarts on that journal and takes one more order, at offset 7
        withRunner { runner ->
            assertEquals(6L, runner.lastSourceOffset())
            produceCommands(sell(105, 1))
            awaitCommitted(8)
            assertEquals(7L, runner.lastSourceOffset())
        }

        // then: the market feed is the first run's two events, the two lost ones, and the new sell resting
        val marketEvents = readAllMarketEvents()
        assertEquals((1L..5L).toList(), marketEvents.map { it.seq() })
        val added = marketEvents.first() as OrderAdded
        assertEquals(0L, added.orderId())
        val trade = marketEvents[1] as TradeEvent
        assertEquals(
            Fill(0, 1, Side.BUY, 100, 5),
            Fill(trade.makerOrderId(), trade.takerOrderId(), trade.takerSide(), trade.price(), trade.quantity()),
        )
        assertEquals(lost.market, marketEvents.drop(firstRunMarketEvents).take(lost.market.size))
        val restedAfterRestart = marketEvents.last() as OrderAdded
        assertEquals(105L, restedAfterRestart.price())
        assertEquals(1L, restedAfterRestart.quantity())

        // and: the account feed has no gap or repeat, and every event is under its user's key
        val accountEvents = readAllAccountEvents()
        val deposits = listOf("1", "1", "2", "2")
        // acceptance and reserved balance, both the seller's
        val restingSell = listOf("1", "1")
        // the buyer's acceptance, the maker's fill, the taker's fill, then two balances each
        val crossingBuy = listOf("2", "1", "2", "2", "2", "1", "1")
        val rejection = listOf("3")
        assertEquals(
            deposits + restingSell + crossingBuy + restingSell + crossingBuy + rejection + restingSell,
            accountEvents.map { it.first },
        )
        assertEquals((1L..25L).toList(), accountEvents.map { it.second.seq() })
        assertEquals(lost.account, accountEvents.drop(firstRunAccountEvents).take(lost.account.size).map { it.second })
    }

    // A service that restarts from a snapshot publishes the events lost after it,
    // numbered on from the sequence numbers the snapshot holds.
    @Test
    fun crashBetweenJournalSyncAndEventPublishAfterACheckpoint() {
        // given: a first run that journals and publishes two deposits and one cross, offsets 0..3
        createTopics()
        produceCommands(*seeds(), sell(100, 5), buy(100, 5))
        withRunner { awaitCommitted(4) }

        // when: the service takes a snapshot, journals a second cross at offsets 4..5
        // and dies before publishing its events
        val lost = crashBeforeEventPublish(sell(101, 5), buy(101, 5), checkpointFirst = true)
        assertEquals(2, lost.market.size)
        assertEquals(9, lost.account.size)

        // and: the service restarts from the snapshot and takes one more order, at offset 6
        withRunner { runner ->
            assertEquals(5L, runner.lastSourceOffset())
            produceCommands(sell(105, 1))
            awaitCommitted(7)
        }

        // then: both feeds have no gap or repeat, and the lost events follow the first run's.
        // Market: 2 from the first run, 2 lost, 1 for the new sell.
        val marketEvents = readAllMarketEvents()
        assertEquals((1L..5L).toList(), marketEvents.map { it.seq() })
        assertEquals(lost.market, marketEvents.drop(firstRunMarketEvents).take(lost.market.size))

        // Account: 13 from the first run, 9 lost, 2 for the new sell.
        val accountEvents = readAllAccountEvents().map { it.second }
        assertEquals((1L..24L).toList(), accountEvents.map { it.seq() })
        assertEquals(lost.account, accountEvents.drop(firstRunAccountEvents).take(lost.account.size))
    }

    // A journal sync that lied loses the journal's tail after its events went out. The restarted
    // service takes the lost command from Kafka again and publishes its events a second time,
    // under the sequence numbers they already had.
    @Test
    fun journalSyncThatDidNotReachTheDisk() {
        val journal = dir.resolve("journal").toFile()
        val journalOnDisk = dir.resolve("journal-on-disk").toFile()

        // given: a first run that journals two deposits and a resting sell, offsets 0..2,
        // and a copy of the journal as it reached the disk
        createTopics()
        produceCommands(*seeds(), sell(100, 5))
        withRunner { awaitCommitted(3) }
        journal.copyRecursively(journalOnDisk)

        // when: a second run journals and publishes a crossing buy at offset 3,
        // and the journal falls back to the copy
        produceCommands(buy(100, 5))
        withRunner { awaitCommitted(4) }
        journal.deleteRecursively()
        journalOnDisk.copyRecursively(journal)

        // and: the service restarts on the shorter journal
        withRunner { runner ->
            awaitUntil("the lost buy is journaled again") { runner.lastSourceOffset() == 3L }
        }

        // then: the trade is on the market feed twice, as sequence number 2 both times
        val trade = Fill(0, 1, Side.BUY, 100, 5)
        assertEquals(listOf(trade, trade), readAllTrades())
        assertEquals(listOf(1L, 2L, 2L), readAllMarketEvents().map { it.seq() })

        // and: the account feed repeats the buy's seven events, 7..13, after the 13 already published
        assertEquals((1L..13L) + (7L..13L), readAllAccountEvents().map { it.second.seq() })
    }

    private fun setMarketTopicConfig(
        name: String,
        value: String?,
    ) {
        val type = if (value == null) AlterConfigOp.OpType.DELETE else AlterConfigOp.OpType.SET
        val topic = ConfigResource(ConfigResource.Type.TOPIC, Topics.EVENTS_MARKET)
        admin().use {
            it
                .incrementalAlterConfigs(mapOf(topic to listOf(AlterConfigOp(ConfigEntry(name, value), type))))
                .all()
                .get()
        }
    }

    // An event Kafka refuses stops the service before the offset commit, and a restart publishes it.
    @Test
    fun eventsKafkaRefusedArePublishedAfterARestart() {
        // given: two deposits and a resting sell at offsets 0..2, published and committed
        createTopics()
        withRunner { runner ->
            produceCommands(*seeds(), sell(100, 5))
            awaitCommitted(3)

            // when: Kafka refuses the event of the sell at offset 3
            setMarketTopicConfig("max.message.bytes", "1")
            produceCommands(sell(101, 5))

            // then: the service stops and the offset stays uncommitted
            assertTimeoutPreemptively(Duration.ofSeconds(30)) {
                assertThrows<IllegalStateException> { runner.awaitTermination() }
            }
            assertEquals(3L, committedOffset())
        }

        // when: Kafka accepts events again, the service restarts and takes one more sell
        setMarketTopicConfig("max.message.bytes", null)
        withRunner { _ ->
            produceCommands(sell(102, 5))
            awaitCommitted(5)
        }

        // then: the feed holds one event per sell, without a gap
        assertEquals(listOf(1L, 2L, 3L), readAllMarketEvents().map { it.seq() })
    }

    // Kafka refuses one event and would accept the next, and the next one still never overtakes it.
    @Test
    fun noEventFollowsOneThatKafkaRefused() {
        // given: two deposits and two resting sells at offsets 0..3, published and committed
        createTopics()
        val cancelled = sell(101, 5)
        withRunner { _ ->
            produceCommands(*seeds(), sell(100, 5), cancelled)
            awaitCommitted(4)
        }

        // when: one poll holds a trade over the size limit and a cancel under it.
        // A batch with one event takes 124 bytes for a trade and 99 for a deletion.
        setMarketTopicConfig("max.message.bytes", "110")
        produceCommands(buy(100, 5), CancelOrderCommand(cancelled.userId(), cancelled.clientOrderId()))
        withRunner { runner ->
            assertTimeoutPreemptively(Duration.ofSeconds(30)) {
                assertThrows<IllegalStateException> { runner.awaitTermination() }
            }
        }

        // then: neither event is in the feed and the offset stays uncommitted
        assertEquals(listOf(1L, 2L), readAllMarketEvents().map { it.seq() })
        assertEquals(4L, committedOffset())

        // when: Kafka accepts events again and the service restarts
        setMarketTopicConfig("max.message.bytes", null)
        withRunner { _ ->
            produceCommands(sell(102, 5))
            awaitCommitted(7)
        }

        // then: the feed is complete and in order
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), readAllMarketEvents().map { it.seq() })
    }
}
