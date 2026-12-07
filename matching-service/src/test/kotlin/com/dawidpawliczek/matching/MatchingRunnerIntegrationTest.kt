package com.dawidpawliczek.matching

import com.dawidpawliczek.contracts.Asset
import com.dawidpawliczek.contracts.Liquidity
import com.dawidpawliczek.contracts.Side
import com.dawidpawliczek.contracts.Topics
import com.dawidpawliczek.contracts.command.Command
import com.dawidpawliczek.contracts.command.CommandCodec
import com.dawidpawliczek.contracts.command.DepositCommand
import com.dawidpawliczek.contracts.command.PlaceOrderCommand
import com.dawidpawliczek.contracts.event.AccountEvent
import com.dawidpawliczek.contracts.event.AccountEventCodec
import com.dawidpawliczek.contracts.event.BalanceChanged
import com.dawidpawliczek.contracts.event.DepositAccepted
import com.dawidpawliczek.contracts.event.MarketEvent
import com.dawidpawliczek.contracts.event.MarketEventCodec
import com.dawidpawliczek.contracts.event.OrderAccepted
import com.dawidpawliczek.contracts.event.OrderAdded
import com.dawidpawliczek.contracts.event.OrderFilled
import com.dawidpawliczek.contracts.event.OrderRejected
import com.dawidpawliczek.contracts.event.TradeEvent
import com.dawidpawliczek.engine.application.OrderService
import com.dawidpawliczek.engine.fact.Fact
import com.dawidpawliczek.engine.ports.CommandLog
import com.dawidpawliczek.engine.ports.EngineOutput
import com.dawidpawliczek.engine.wire.SnapshotCodec
import com.dawidpawliczek.matching.adapter.FeedTranslator
import com.dawidpawliczek.matching.adapter.FileCommandSegmentedLog
import com.dawidpawliczek.matching.adapter.FileSnapshotStore
import org.apache.kafka.clients.admin.Admin
import org.apache.kafka.clients.admin.NewTopic
import org.apache.kafka.clients.consumer.ConsumerConfig
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.clients.consumer.OffsetAndMetadata
import org.apache.kafka.clients.producer.KafkaProducer
import org.apache.kafka.clients.producer.ProducerConfig
import org.apache.kafka.clients.producer.ProducerRecord
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.serialization.ByteArrayDeserializer
import org.apache.kafka.common.serialization.ByteArraySerializer
import org.apache.kafka.common.serialization.StringDeserializer
import org.apache.kafka.common.serialization.StringSerializer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.kafka.KafkaContainer
import org.testcontainers.utility.DockerImageName
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.time.Duration
import java.util.Properties
import java.util.UUID

@Testcontainers
class MatchingRunnerIntegrationTest {
    @Container
    val kafka = KafkaContainer(DockerImageName.parse("apache/kafka:4.3.1"))

    @TempDir
    lateinit var dir: Path

    private val commandsPartition = TopicPartition(Topics.COMMANDS, 0)

    private fun admin(): Admin = Admin.create(Properties().apply { put("bootstrap.servers", kafka.bootstrapServers) })

    private fun createTopics() {
        admin().use {
            it
                .createTopics(
                    listOf(
                        NewTopic(Topics.COMMANDS, 1, 1),
                        NewTopic(Topics.EVENTS_MARKET, 1, 1),
                        NewTopic(Topics.EVENTS_ACCOUNT, 1, 1),
                    ),
                ).all()
                .get()
        }
    }

    // Appends the commands to the commands topic and returns the offset each one got.
    private fun produceCommands(vararg commands: Command): List<Long> =
        KafkaProducer<String, ByteArray>(
            Properties().apply {
                put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.bootstrapServers)
                put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer::class.java.name)
                put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer::class.java.name)
            },
        ).use { producer ->
            commands.map { producer.send(ProducerRecord(Topics.COMMANDS, CommandCodec.encode(it))).get().offset() }
        }

    // The offset the service has committed: the next command it would read after a restart.
    private fun committedOffset(): Long? =
        admin().use {
            it
                .listConsumerGroupOffsets("matching")
                .partitionsToOffsetAndMetadata()
                .get()[commandsPartition]
                ?.offset()
        }

    private data class Fill(
        val makerOrderId: Long,
        val takerOrderId: Long,
        val takerSide: Side,
        val price: Long,
        val quantity: Long,
    )

    private fun readAllTrades(): List<Fill> =
        readAllMarketEvents().filterIsInstance<TradeEvent>().map {
            Fill(it.makerOrderId(), it.takerOrderId(), it.takerSide(), it.price(), it.quantity())
        }

    private fun readAllMarketEvents(): List<MarketEvent> {
        KafkaConsumer<String, ByteArray>(
            Properties().apply {
                put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.bootstrapServers)
                put(ConsumerConfig.GROUP_ID_CONFIG, "trades-reader-${UUID.randomUUID()}")
                put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer::class.java.name)
                put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer::class.java.name)
                put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest")
            },
        ).use { consumer ->
            consumer.assign(listOf(TopicPartition(Topics.EVENTS_MARKET, 0)))
            consumer.seekToBeginning(consumer.assignment())
            val events = mutableListOf<MarketEvent>()
            val deadline = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < deadline) {
                for (record in consumer.poll(Duration.ofMillis(250))) {
                    events.add(MarketEventCodec.decode(record.value()))
                }
            }
            return events
        }
    }

    private fun readAllAccountEvents(): List<Pair<String, AccountEvent>> {
        KafkaConsumer<String, ByteArray>(
            Properties().apply {
                put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.bootstrapServers)
                put(ConsumerConfig.GROUP_ID_CONFIG, "account-reader-${UUID.randomUUID()}")
                put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer::class.java.name)
                put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer::class.java.name)
                put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest")
            },
        ).use { consumer ->
            consumer.assign(listOf(TopicPartition(Topics.EVENTS_ACCOUNT, 0)))
            consumer.seekToBeginning(consumer.assignment())
            val events = mutableListOf<Pair<String, AccountEvent>>()
            val deadline = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < deadline) {
                for (record in consumer.poll(Duration.ofMillis(250))) {
                    events.add(record.key() to AccountEventCodec.decode(record.value()))
                }
            }
            return events
        }
    }

    private fun awaitUntil(
        description: String,
        timeoutMillis: Long = 60_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(100)
        }
        throw AssertionError("timed out waiting for: $description")
    }

    private var nextClientOrderId = 1L

    // User 1 is the seller in every test.
    private fun sell(
        price: Long,
        quantity: Long,
    ) = PlaceOrderCommand(1, nextClientOrderId++, Side.SELL, price, false, quantity)

    // User 2 is the buyer in every test.
    private fun buy(
        price: Long,
        quantity: Long,
    ) = PlaceOrderCommand(2, nextClientOrderId++, Side.BUY, price, false, quantity)

    // Funds both sides: user 1 gets base to sell, user 2 gets quote to buy with.
    private fun seeds() =
        arrayOf<Command>(
            DepositCommand(1, 1, Asset.BASE, 1_000_000),
            DepositCommand(2, 1, Asset.QUOTE, 1_000_000),
        )

    // What a run publishes for seeds(), sell(100, 5), buy(100, 5), the start of both crash tests.
    // Market feed: the sell resting, then the trade.
    private val firstRunMarketEvents = 2

    // Account feed: 2 per deposit, 2 for the resting sell, 7 for the crossing buy.
    private val firstRunAccountEvents = 2 * 2 + 2 + 7

    // Runs a matching service on the test's data directory for the length of the block.
    private fun withRunner(
        metricsPort: Int? = null,
        checkpointEveryRecords: Long = 0,
        block: (MatchingRunner) -> Unit,
    ) = MatchingRunner(
        kafka.bootstrapServers,
        dir,
        metricsPort = metricsPort,
        checkpointEveryRecords = checkpointEveryRecords,
    ).use { runner ->
        runner.start()
        block(runner)
    }

    // Waits until the service has processed and committed every command below the offset.
    private fun awaitCommitted(offset: Long) = awaitUntil("committed offset $offset") { committedOffset() == offset }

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
    private fun crashBeforeFlush(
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
    fun noDuplicatesAfterLostCommit() {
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

    // A service with an empty journal reads the commands topic from its beginning.
    @Test
    fun startsFromEarliestWhenWalEmpty() {
        // given: four commands, offsets 0..3, produced before any service ran
        createTopics()
        produceCommands(*seeds(), sell(100, 5), buy(100, 5))

        // when: the service starts for the first time
        withRunner { runner ->
            // then: it processed all four, so the next offset to read is 4
            awaitCommitted(4)
            assertEquals(3L, runner.lastSourceOffset())
        }

        // and: the sell, order 0, traded with the buy, order 1
        assertEquals(listOf(Fill(0, 1, Side.BUY, 100, 5)), readAllTrades())
    }

    // The journal position the snapshot in the data directory covers.
    private fun snapshotPosition(): Long = SnapshotCodec.decode(FileSnapshotStore(dir.resolve("snapshots")).load().get()).walPosition()

    // A service counts its journal records and takes a checkpoint every N of them.
    @Test
    fun takesACheckpointEveryNRecords() {
        // given: four commands on the topic
        createTopics()
        produceCommands(*seeds(), sell(100, 5), buy(100, 5))

        // when: a service that takes a checkpoint every two records processes them
        withRunner(checkpointEveryRecords = 2) {
            awaitCommitted(4)
        }

        // then: a snapshot covers at least two records. Where exactly depends on how the four
        // commands fell into batches, because a checkpoint happens between batches.
        assertTrue(snapshotPosition() in 2..4, "the snapshot is at position ${snapshotPosition()}")
    }

    // An operator's POST /checkpoint makes the service take a checkpoint and returns its result.
    @Test
    fun takesACheckpointOnAnHttpRequest() {
        // given: a service with its HTTP port open that has processed four commands
        createTopics()
        produceCommands(*seeds(), sell(100, 5), buy(100, 5))
        withRunner(metricsPort = 0) { runner ->
            awaitCommitted(4)

            // when: the operator posts a checkpoint request
            val response =
                HttpClient.newHttpClient().send(
                    HttpRequest
                        .newBuilder(URI.create("http://localhost:${runner.opsPort()}/checkpoint"))
                        .POST(HttpRequest.BodyPublishers.noBody())
                        .build(),
                    HttpResponse.BodyHandlers.ofString(),
                )

            // then: the answer reports a checkpoint at the end of the journal
            assertEquals(200, response.statusCode())
            assertTrue(response.body().startsWith("checkpoint at journal position 4: "), response.body())
        }

        // and: the snapshot on disk covers all four records
        assertEquals(4, snapshotPosition())
    }

    // A deposit goes to the account feed under the user's key: the acceptance, then the new balance.
    @Test
    fun depositReachesAccountTopicKeyedByUser() {
        // given: one deposit for user 42
        createTopics()
        produceCommands(DepositCommand(42, 314, Asset.QUOTE, 1000))

        // when: the service processes it
        withRunner { awaitCommitted(1) }

        // then: two account events keyed "42", numbered 1 and 2
        val records = readAllAccountEvents()
        assertEquals(2, records.size)
        val (key, event) = records.first()
        assertEquals("42", key)
        val accepted = event as DepositAccepted
        assertEquals(42L, accepted.userId())
        assertEquals(314L, accepted.clientDepositId())
        assertEquals(Asset.QUOTE, accepted.asset())
        assertEquals(1000L, accepted.quantity())
        assertEquals(1L, accepted.seq())
        assertEquals("42" to BalanceChanged(2, accepted.timestamp(), 42, Asset.QUOTE, 1000, 0), records.last())
    }

    // An accepted order goes to the account feed under its owner's key.
    @Test
    fun acceptedOrderReachesAccountTopicKeyedByUser() {
        // given: user 1 deposits base and places a sell with client order id 77
        createTopics()
        produceCommands(DepositCommand(1, 1, Asset.BASE, 10), PlaceOrderCommand(1, 77, Side.SELL, 100, false, 5))

        // when: the service processes both
        withRunner { awaitCommitted(2) }

        // then: the acceptance is keyed "1". It is account event 3, after the deposit's two,
        // and the order gets id 0 as the first order the engine accepted.
        val (key, event) = readAllAccountEvents().single { it.second is OrderAccepted }
        assertEquals("1", key)
        assertEquals(OrderAccepted(3, event.timestamp(), 1, 77, 0, Side.SELL, 100, false, 5), event)
    }

    // A trade is private on the account feed: each party gets its own fill, maker first,
    // then both parties' balance changes.
    @Test
    fun tradeFillsAndRebalancesBothPartiesPrivatelyKeyedByUser() {
        // given: both users funded, user 1's sell resting at 100
        // when: user 2's buy crosses it
        createTopics()
        produceCommands(*seeds(), sell(100, 5), buy(100, 5))
        withRunner { awaitCommitted(4) }

        // then: the buy produced account events 7..13, each under its user's key.
        // Events 1..6 came before it: 2 per deposit and 2 for the resting sell.
        val events = readAllAccountEvents()
        val beforeTheBuy = 6
        val timestamp = events.last().second.timestamp()
        assertEquals(
            listOf(
                "2" to OrderAccepted(7, timestamp, 2, 2, 1, Side.BUY, 100, false, 5),
                "1" to OrderFilled(8, timestamp, 1, 1, 0, Side.SELL, Liquidity.MAKER, 100, 5),
                "2" to OrderFilled(9, timestamp, 2, 2, 1, Side.BUY, Liquidity.TAKER, 100, 5),
                "2" to BalanceChanged(10, timestamp, 2, Asset.QUOTE, 1_000_000 - 500, 0),
                "2" to BalanceChanged(11, timestamp, 2, Asset.BASE, 5, 0),
                "1" to BalanceChanged(12, timestamp, 1, Asset.QUOTE, 500, 0),
                "1" to BalanceChanged(13, timestamp, 1, Asset.BASE, 1_000_000 - 5, 0),
            ),
            events.drop(beforeTheBuy),
        )
    }

    // An order its user cannot pay for is rejected on the account feed and never trades.
    @Test
    fun nsfOrderEmitsOrderRejectedOnAccountTopic() {
        // given: a buy from user 2, who has no deposit
        createTopics()
        produceCommands(buy(100, 5))

        // when: the service processes it
        withRunner { awaitCommitted(1) }

        // then: no trade, and one rejection keyed "2"
        assertEquals(emptyList<Fill>(), readAllTrades())
        val records = readAllAccountEvents()
        assertEquals(1, records.size)
        val (key, event) = records.first()
        assertEquals("2", key)
        val rejected = event as OrderRejected
        assertEquals(2L, rejected.userId())
    }

    // Events a crash loses between the journal sync and the producer flush are published
    // after the restart: once, in order, identical to what the crashed run produced.
    @Test
    fun recoveryRepublishesEventsLostBetweenWalSyncAndProducerFlush() {
        // given: a first run that journals and publishes two deposits and one cross, offsets 0..3
        createTopics()
        produceCommands(*seeds(), sell(100, 5), buy(100, 5))
        withRunner { awaitCommitted(4) }

        // when: a second cross and an order from unfunded user 3 are journaled at offsets 4..6
        // and the service dies before publishing their events
        val broke = PlaceOrderCommand(3, 1, Side.BUY, 100, false, 1)
        val lost = crashBeforeFlush(sell(101, 5), buy(101, 5), broke)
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
    fun recoveryFromASnapshotRepublishesEventsLostAfterIt() {
        // given: a first run that journals and publishes two deposits and one cross, offsets 0..3
        createTopics()
        produceCommands(*seeds(), sell(100, 5), buy(100, 5))
        withRunner { awaitCommitted(4) }

        // when: the service takes a snapshot, journals a second cross at offsets 4..5
        // and dies before publishing its events
        val lost = crashBeforeFlush(sell(101, 5), buy(101, 5), checkpointFirst = true)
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
}
