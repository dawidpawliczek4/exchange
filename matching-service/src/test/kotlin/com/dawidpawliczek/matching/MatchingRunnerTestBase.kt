package com.dawidpawliczek.matching

import com.dawidpawliczek.contracts.Asset
import com.dawidpawliczek.contracts.SelfTradePrevention
import com.dawidpawliczek.contracts.Side
import com.dawidpawliczek.contracts.Topics
import com.dawidpawliczek.contracts.command.Command
import com.dawidpawliczek.contracts.command.CommandCodec
import com.dawidpawliczek.contracts.command.DepositCommand
import com.dawidpawliczek.contracts.command.PlaceOrderCommand
import com.dawidpawliczek.contracts.event.AccountEvent
import com.dawidpawliczek.contracts.event.AccountEventCodec
import com.dawidpawliczek.contracts.event.MarketEvent
import com.dawidpawliczek.contracts.event.MarketEventCodec
import com.dawidpawliczek.contracts.event.TradeEvent
import org.apache.kafka.clients.admin.Admin
import org.apache.kafka.clients.admin.NewTopic
import org.apache.kafka.clients.consumer.ConsumerConfig
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.clients.producer.KafkaProducer
import org.apache.kafka.clients.producer.ProducerConfig
import org.apache.kafka.clients.producer.ProducerRecord
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.serialization.ByteArrayDeserializer
import org.apache.kafka.common.serialization.ByteArraySerializer
import org.apache.kafka.common.serialization.StringDeserializer
import org.apache.kafka.common.serialization.StringSerializer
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
abstract class MatchingRunnerTestBase {
    @Container
    val kafka = KafkaContainer(DockerImageName.parse("apache/kafka:4.3.1"))

    @TempDir
    lateinit var dir: Path

    protected val commandsPartition = TopicPartition(Topics.COMMANDS, 0)

    protected fun admin(): Admin = Admin.create(Properties().apply { put("bootstrap.servers", kafka.bootstrapServers) })

    protected fun createTopics() {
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
    protected fun produceCommands(vararg commands: Command): List<Long> =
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
    protected fun committedOffset(): Long? =
        admin().use {
            it
                .listConsumerGroupOffsets("matching")
                .partitionsToOffsetAndMetadata()
                .get()[commandsPartition]
                ?.offset()
        }

    protected data class Fill(
        val makerOrderId: Long,
        val takerOrderId: Long,
        val takerSide: Side,
        val price: Long,
        val quantity: Long,
    )

    protected fun readAllTrades(): List<Fill> =
        readAllMarketEvents().filterIsInstance<TradeEvent>().map {
            Fill(it.makerOrderId(), it.takerOrderId(), it.takerSide(), it.price(), it.quantity())
        }

    protected fun readAllMarketEvents(): List<MarketEvent> {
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

    protected fun readAllAccountEvents(): List<Pair<String, AccountEvent>> {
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

    protected fun awaitUntil(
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
    protected fun sell(
        price: Long,
        quantity: Long,
    ) = PlaceOrderCommand(1, nextClientOrderId++, Side.SELL, price, false, quantity, SelfTradePrevention.CANCEL_MAKER)

    // User 2 is the buyer in every test.
    protected fun buy(
        price: Long,
        quantity: Long,
    ) = PlaceOrderCommand(2, nextClientOrderId++, Side.BUY, price, false, quantity, SelfTradePrevention.CANCEL_MAKER)

    // Funds both sides: user 1 gets base to sell, user 2 gets quote to buy with.
    protected fun seeds() =
        arrayOf<Command>(
            DepositCommand(1, 1, Asset.BASE, 1_000_000),
            DepositCommand(2, 1, Asset.QUOTE, 1_000_000),
        )

    // Runs a matching service on the test's data directory for the length of the block.
    protected fun withRunner(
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
    protected fun awaitCommitted(offset: Long) = awaitUntil("committed offset $offset") { committedOffset() == offset }
}
