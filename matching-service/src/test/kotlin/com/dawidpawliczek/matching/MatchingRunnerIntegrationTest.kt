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
import com.dawidpawliczek.engine.ports.NoSnapshotStore
import com.dawidpawliczek.matching.adapter.FeedTranslator
import com.dawidpawliczek.matching.adapter.FileCommandLog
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
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.kafka.KafkaContainer
import org.testcontainers.utility.DockerImageName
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

    private fun produceCommands(vararg commands: Command) {
        KafkaProducer<String, ByteArray>(
            Properties().apply {
                put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.bootstrapServers)
                put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer::class.java.name)
                put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer::class.java.name)
            },
        ).use { producer ->
            for (command in commands) {
                producer.send(ProducerRecord(Topics.COMMANDS, CommandCodec.encode(command))).get()
            }
        }
    }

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

    private fun sell(
        price: Long,
        quantity: Long,
    ) = PlaceOrderCommand(1, nextClientOrderId++, Side.SELL, price, false, quantity)

    private fun buy(
        price: Long,
        quantity: Long,
    ) = PlaceOrderCommand(2, nextClientOrderId++, Side.BUY, price, false, quantity)

    private fun seeds() =
        arrayOf<Command>(
            DepositCommand(1, 1, Asset.BASE, 1_000_000),
            DepositCommand(2, 1, Asset.QUOTE, 1_000_000),
        )

    @Test
    fun noDuplicatesAfterLostCommit() {
        createTopics()
        val journal = dir.resolve("journal.bin")
        produceCommands(*seeds(), sell(100, 5), sell(101, 5), buy(100, 5))

        MatchingRunner(kafka.bootstrapServers, journal).use { runner ->
            runner.start()
            awaitUntil("runner1 processed offsets 0..4") { runner.lastSourceOffset() == 4L }
        }

        admin().use {
            it
                .alterConsumerGroupOffsets("matching", mapOf(commandsPartition to OffsetAndMetadata(0)))
                .all()
                .get()
        }

        MatchingRunner(kafka.bootstrapServers, journal).use { runner ->
            runner.start()
            produceCommands(buy(101, 5))
            awaitUntil("runner2 committed offset 6") { committedOffset() == 6L }
            assertEquals(5L, runner.lastSourceOffset())
        }

        val trades = readAllTrades()
        assertEquals(
            listOf(
                Fill(0, 2, Side.BUY, 100, 5),
                Fill(1, 3, Side.BUY, 101, 5),
            ),
            trades,
        )
    }

    @Test
    fun startsFromEarliestWhenWalEmpty() {
        createTopics()
        produceCommands(*seeds(), sell(100, 5), buy(100, 5))

        MatchingRunner(kafka.bootstrapServers, dir.resolve("journal.bin")).use { runner ->
            runner.start()
            awaitUntil("runner committed offset 4") { committedOffset() == 4L }
            assertEquals(3L, runner.lastSourceOffset())
        }

        assertEquals(listOf(Fill(0, 1, Side.BUY, 100, 5)), readAllTrades())
    }

    @Test
    fun depositReachesAccountTopicKeyedByUser() {
        createTopics()
        produceCommands(DepositCommand(42, 314, Asset.QUOTE, 1000))

        MatchingRunner(kafka.bootstrapServers, dir.resolve("journal.bin")).use { runner ->
            runner.start()
            awaitUntil("runner committed offset 1") { committedOffset() == 1L }
        }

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

    @Test
    fun acceptedOrderReachesAccountTopicKeyedByUser() {
        createTopics()
        produceCommands(DepositCommand(1, 1, Asset.BASE, 10), PlaceOrderCommand(1, 77, Side.SELL, 100, false, 5))

        MatchingRunner(kafka.bootstrapServers, dir.resolve("journal.bin")).use { runner ->
            runner.start()
            awaitUntil("runner committed offset 2") { committedOffset() == 2L }
        }

        val (key, event) = readAllAccountEvents().single { it.second is OrderAccepted }
        assertEquals("1", key)
        assertEquals(OrderAccepted(3, event.timestamp(), 1, 77, 0, Side.SELL, 100, false, 5), event)
    }

    @Test
    fun tradeFillsAndRebalancesBothPartiesPrivatelyKeyedByUser() {
        createTopics()
        produceCommands(*seeds(), sell(100, 5), buy(100, 5))

        MatchingRunner(kafka.bootstrapServers, dir.resolve("journal.bin")).use { runner ->
            runner.start()
            awaitUntil("runner committed offset 4") { committedOffset() == 4L }
        }

        val events = readAllAccountEvents()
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
            events.drop(6),
        )
    }

    @Test
    fun nsfOrderEmitsOrderRejectedOnAccountTopic() {
        createTopics()
        produceCommands(buy(100, 5))

        MatchingRunner(kafka.bootstrapServers, dir.resolve("journal.bin")).use { runner ->
            runner.start()
            awaitUntil("runner committed offset 1") { committedOffset() == 1L }
        }

        assertEquals(emptyList<Fill>(), readAllTrades())
        val records = readAllAccountEvents()
        assertEquals(1, records.size)
        val (key, event) = records.first()
        assertEquals("2", key)
        val rejected = event as OrderRejected
        assertEquals(2L, rejected.userId())
    }

    @Test
    fun recoveryRepublishesEventsLostBetweenWalSyncAndProducerFlush() {
        createTopics()
        val journal = dir.resolve("journal.bin")
        produceCommands(*seeds(), sell(100, 5), buy(100, 5))

        MatchingRunner(kafka.bootstrapServers, journal).use { runner ->
            runner.start()
            awaitUntil("runner1 committed offset 4") { committedOffset() == 4L }
        }

        val broke = PlaceOrderCommand(3, 1, Side.BUY, 100, false, 1)
        produceCommands(sell(101, 5), buy(101, 5), broke)
        val neverFlushedMarket = mutableListOf<MarketEvent>()
        val neverFlushedAccount = mutableListOf<AccountEvent>()
        val log = FileCommandLog(journal)
        val translator = FeedTranslator(2, 13)
        val crashed =
            OrderService(log, { timestamp, facts ->
                val translated = translator.translate(timestamp, facts)
                neverFlushedMarket.addAll(translated.market)
                neverFlushedAccount.addAll(translated.account)
            }, NoSnapshotStore())
        crashed.submit(sell(101, 5), 4).join()
        crashed.submit(buy(101, 5), 5).join()
        crashed.submit(broke, 6).join()
        crashed.close()
        log.close()
        assertEquals(2, neverFlushedMarket.size)
        assertEquals(10, neverFlushedAccount.size)
        assertEquals(listOf(Fill(0, 1, Side.BUY, 100, 5)), readAllTrades())

        MatchingRunner(kafka.bootstrapServers, journal).use { runner ->
            runner.start()
            assertEquals(6L, runner.lastSourceOffset())
            produceCommands(sell(105, 1))
            awaitUntil("runner2 committed offset 8") { committedOffset() == 8L }
            assertEquals(7L, runner.lastSourceOffset())
        }

        val marketEvents = readAllMarketEvents()
        assertEquals((1L..5L).toList(), marketEvents.map { it.seq() })
        val added = marketEvents.first() as OrderAdded
        assertEquals(0L, added.orderId())
        val trade = marketEvents[1] as TradeEvent
        assertEquals(
            Fill(0, 1, Side.BUY, 100, 5),
            Fill(trade.makerOrderId(), trade.takerOrderId(), trade.takerSide(), trade.price(), trade.quantity()),
        )
        assertEquals(neverFlushedMarket, marketEvents.drop(2).take(2))
        val restedAfterRestart = marketEvents.last() as OrderAdded
        assertEquals(105L, restedAfterRestart.price())
        assertEquals(1L, restedAfterRestart.quantity())

        val accountEvents = readAllAccountEvents()
        val placeAndTrade = listOf("2", "1", "2", "2", "2", "1", "1")
        assertEquals(
            listOf("1", "1", "2", "2", "1", "1") + placeAndTrade + listOf("1", "1") + placeAndTrade + listOf("3", "1", "1"),
            accountEvents.map { it.first },
        )
        assertEquals((1L..25L).toList(), accountEvents.map { it.second.seq() })
        assertEquals(neverFlushedAccount, accountEvents.drop(13).take(10).map { it.second })
    }
}
