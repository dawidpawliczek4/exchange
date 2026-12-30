package com.dawidpawliczek.matching

import com.dawidpawliczek.contracts.Topics
import com.dawidpawliczek.contracts.command.CancelOrderCommand
import com.dawidpawliczek.contracts.command.Command
import com.dawidpawliczek.contracts.command.CommandCodec
import com.dawidpawliczek.contracts.command.DepositCommand
import com.dawidpawliczek.contracts.command.PlaceOrderCommand
import com.dawidpawliczek.engine.application.OrderService
import com.dawidpawliczek.engine.ports.CommandLog
import com.dawidpawliczek.matching.adapter.FeedTranslator
import com.dawidpawliczek.matching.adapter.FileCommandSegmentedLog
import com.dawidpawliczek.matching.adapter.FileSnapshotStore
import com.dawidpawliczek.matching.adapter.KafkaEngineOutput
import com.dawidpawliczek.matching.adapter.KafkaFeedWatermark
import com.dawidpawliczek.matching.adapter.SyncMode
import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.Timer
import io.micrometer.core.instrument.binder.jvm.JvmGcMetrics
import io.micrometer.core.instrument.binder.kafka.KafkaClientMetrics
import io.micrometer.prometheusmetrics.PrometheusConfig
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry
import org.apache.kafka.clients.consumer.ConsumerConfig
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.clients.producer.KafkaProducer
import org.apache.kafka.clients.producer.ProducerConfig
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.errors.WakeupException
import org.apache.kafka.common.serialization.ByteArrayDeserializer
import org.apache.kafka.common.serialization.ByteArraySerializer
import org.apache.kafka.common.serialization.StringDeserializer
import org.apache.kafka.common.serialization.StringSerializer
import java.lang.System.Logger.Level
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.Properties
import java.util.concurrent.CompletableFuture

class MatchingRunner(
    private val bootstrapServers: String,
    private val dataDir: Path,
    private val heartbeatPath: Path? = null,
    private val metricsPort: Int? = null,
    private val checkpointEveryRecords: Long = 0,
    private val groupId: String = "matching",
    private val syncMode: SyncMode = SyncMode.BATCH,
) : AutoCloseable {
    private val log = System.getLogger(MatchingRunner::class.java.name)

    @Volatile
    private var stopped = false
    private var loopThread: Thread? = null

    @Volatile
    private var loopFailure: Throwable? = null
    private val commandsPartition = TopicPartition(Topics.COMMANDS, 0)
    private lateinit var producer: KafkaProducer<String, ByteArray>
    private lateinit var consumer: KafkaConsumer<String, ByteArray>
    private lateinit var output: KafkaEngineOutput
    private lateinit var commandLog: CommandLog
    private lateinit var orderService: OrderService
    private lateinit var registry: PrometheusMeterRegistry
    private lateinit var placeCounter: Counter
    private lateinit var cancelCounter: Counter
    private lateinit var depositCounter: Counter
    private lateinit var commandTimer: Timer
    private lateinit var batchEngineTimer: Timer
    private lateinit var batchPublishTimer: Timer
    private lateinit var gcMetrics: JvmGcMetrics
    private lateinit var consumerMetrics: KafkaClientMetrics
    private lateinit var producerMetrics: KafkaClientMetrics
    private var opsServer: OpsServer? = null

    fun start() {
        if (loopThread != null) return
        producer =
            KafkaProducer(
                Properties().apply {
                    put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers)
                    put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer::class.java.name)
                    put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer::class.java.name)
                    put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true)
                    put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, Int.MAX_VALUE)
                    put(ProducerConfig.MAX_BLOCK_MS_CONFIG, Long.MAX_VALUE)
                    put(ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, 1)
                    put(ProducerConfig.BATCH_SIZE_CONFIG, PRODUCER_BATCH_BYTES)
                },
            )
        consumer =
            KafkaConsumer(
                Properties().apply {
                    put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers)
                    put(ConsumerConfig.GROUP_ID_CONFIG, groupId)
                    put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer::class.java.name)
                    put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer::class.java.name)
                    put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest")
                    put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false)
                },
            )
        val publishedMarketSeq = KafkaFeedWatermark.lastPublishedSeq(bootstrapServers, Topics.EVENTS_MARKET)
        val publishedAccountSeq = KafkaFeedWatermark.lastPublishedSeq(bootstrapServers, Topics.EVENTS_ACCOUNT)
        commandLog = FileCommandSegmentedLog(dataDir.resolve("journal"), syncMode = syncMode)
        val translator = FeedTranslator(publishedMarketSeq, publishedAccountSeq)
        output = KafkaEngineOutput(producer, translator)
        orderService =
            OrderService(
                commandLog,
                output,
                FileSnapshotStore(dataDir.resolve("snapshots")),
                System::currentTimeMillis,
                checkpointEveryRecords,
            )
        translator.recovered()
        output.flush()
        registry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT)
        registry.config().commonTags("application", "matching-service")
        placeCounter = registry.counter("exchange.commands.processed", "type", "place")
        cancelCounter = registry.counter("exchange.commands.processed", "type", "cancel")
        depositCounter = registry.counter("exchange.commands.processed", "type", "deposit")
        commandTimer = Timer.builder("exchange.commands.latency").publishPercentileHistogram().register(registry)
        batchEngineTimer = Timer.builder("exchange.batch.engine.latency").publishPercentileHistogram().register(registry)
        batchPublishTimer = Timer.builder("exchange.batch.publish.latency").publishPercentileHistogram().register(registry)
        gcMetrics = JvmGcMetrics().also { it.bindTo(registry) }
        consumerMetrics = KafkaClientMetrics(consumer).also { it.bindTo(registry) }
        producerMetrics = KafkaClientMetrics(producer).also { it.bindTo(registry) }
        loopThread = Thread(::runLoop, "matching-runner").also { it.start() }

        if (metricsPort != null) {
            opsServer = OpsServer(metricsPort, { registry.scrape() }, { orderService.requestCheckpoint() })
        }
    }

    fun opsPort(): Int? = opsServer?.port

    fun awaitTermination() {
        loopThread?.join()
        loopFailure?.let { throw IllegalStateException("matching service stopped on a failure", it) }
    }

    fun lastSourceOffset(): Long = orderService.lastSourceOffset()

    override fun close() {
        val thread = loopThread ?: return
        stopped = true
        consumer.wakeup()
        thread.join(STOP_GRACE_MILLIS)
        if (thread.isAlive) producer.close(Duration.ZERO)
        thread.join()
    }

    private fun runLoop() {
        try {
            consumer.assign(listOf(commandsPartition))
            val wal = orderService.lastSourceOffset()
            if (wal >= 0) consumer.seek(commandsPartition, wal + 1)
            val heartbeatIntervalMillis = 5_000L
            var lastHeartbeat = 0L
            while (!stopped) {
                val records = consumer.poll(Duration.ofMillis(100))

                if (heartbeatPath != null) {
                    val now = System.currentTimeMillis()
                    if (now - lastHeartbeat >= heartbeatIntervalMillis) {
                        Files.write(heartbeatPath, ByteArray(0))
                        lastHeartbeat = now
                    }
                }

                if (records.isEmpty) continue

                batchEngineTimer.record<Unit> {
                    val futures = ArrayList<CompletableFuture<Void>>(records.count())
                    for (record in records) {
                        val cmd = CommandCodec.decode(record.value())
                        futures.add(orderService.submit(cmd, record.offset()))
                        incrementCounter(cmd)
                    }

                    CompletableFuture.allOf(*futures.toTypedArray()).join()
                }

                batchPublishTimer.record<Unit> {
                    output.flush()
                }

                val publishedAt = System.currentTimeMillis()
                for (record in records) {
                    commandTimer.record(Duration.ofMillis(publishedAt - record.timestamp()))
                }
                consumer.commitSync()
            }
        } catch (_: WakeupException) {
        } catch (e: Throwable) {
            log.log(Level.ERROR, "matching loop stopped", e)
            loopFailure = e
        } finally {
            opsServer?.close()
            consumer.close()
            orderService.close()
            producer.close()
            commandLog.close()
            registry.close()
            consumerMetrics.close()
            producerMetrics.close()
            gcMetrics.close()
        }
    }

    private fun incrementCounter(cmd: Command) {
        when (cmd) {
            is PlaceOrderCommand -> placeCounter.increment()
            is CancelOrderCommand -> cancelCounter.increment()
            is DepositCommand -> depositCounter.increment()
        }
    }

    private companion object {
        const val STOP_GRACE_MILLIS = 5_000L
        const val PRODUCER_BATCH_BYTES = 512 * 1024
    }
}
