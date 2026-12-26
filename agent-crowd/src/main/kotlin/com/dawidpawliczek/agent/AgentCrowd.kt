package com.dawidpawliczek.agent

import com.dawidpawliczek.contracts.Asset
import com.dawidpawliczek.contracts.SelfTradePrevention
import com.dawidpawliczek.contracts.Side
import com.dawidpawliczek.contracts.Topics
import com.dawidpawliczek.contracts.command.Command
import com.dawidpawliczek.contracts.command.CommandCodec
import com.dawidpawliczek.contracts.command.DepositCommand
import com.dawidpawliczek.contracts.command.PlaceOrderCommand
import com.sun.net.httpserver.HttpServer
import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.binder.kafka.KafkaClientMetrics
import io.micrometer.prometheusmetrics.PrometheusConfig
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry
import org.apache.kafka.clients.producer.KafkaProducer
import org.apache.kafka.clients.producer.ProducerConfig
import org.apache.kafka.clients.producer.ProducerRecord
import org.apache.kafka.common.serialization.ByteArraySerializer
import org.apache.kafka.common.serialization.StringSerializer
import java.net.InetSocketAddress
import java.sql.SQLException
import java.util.Properties
import java.util.SplittableRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

private const val FIRST_BOT_USER_ID = 1_000_000L
private const val CASH_PER_BOT = 1_000_000_000L
private const val ASSET_PER_BOT = 1_000_000L
private const val SEED_RETRY_INTERVAL_MS = 1_000L
private const val METRICS_PORT = 9401

fun main() {
    val bootstrapServers = System.getenv("KAFKA_BOOTSTRAP_SERVERS") ?: "localhost:9092"
    val botCount = System.getenv("BOT_COUNT")?.toInt() ?: 100
    val midPrice = System.getenv("MID_PRICE")?.toLong() ?: 10_000L
    val priceBand = System.getenv("PRICE_BAND")?.toLong() ?: 100L
    val seed = System.getenv("SEED")?.toLong() ?: 42L
    val databaseUrl = System.getenv("DATABASE_URL") ?: "jdbc:postgresql://localhost:5432/exchange"
    val databaseUsername = System.getenv("DATABASE_USERNAME") ?: "exchange"
    val databasePassword = System.getenv("DATABASE_PASSWORD") ?: "exchange"

    val registry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT)
    registry.config().commonTags("application", "agent-crowd")
    val metricsServer = serveMetrics(registry)

    awaitBotAccounts(databaseUrl, databaseUsername, databasePassword, botCount)

    val producer =
        KafkaProducer<String, ByteArray>(
            Properties().apply {
                put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers)
                put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer::class.java.name)
                put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer::class.java.name)
                put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true)
            },
        )
    KafkaClientMetrics(producer).bindTo(registry)
    Runtime.getRuntime().addShutdownHook(
        Thread {
            producer.close()
            metricsServer.stop(0)
        },
    )

    val master = SplittableRandom(seed)
    val done = CountDownLatch(botCount)
    Executors.newVirtualThreadPerTaskExecutor().use { executor ->
        repeat(botCount) { i ->
            val bot = ZeroIntelligenceBot(FIRST_BOT_USER_ID + i, midPrice, priceBand, master.split(), registry)
            executor.submit {
                try {
                    bot.run(producer)
                } finally {
                    done.countDown()
                }
            }
        }
        done.await()
    }
}

private fun serveMetrics(registry: PrometheusMeterRegistry): HttpServer {
    val server = HttpServer.create(InetSocketAddress(METRICS_PORT), 0)
    server.createContext("/metrics") { http ->
        val body = registry.scrape().toByteArray()
        http.responseHeaders.add("Content-Type", "text/plain; version=0.0.4; charset=utf-8")
        http.sendResponseHeaders(200, body.size.toLong())
        http.responseBody.use { it.write(body) }
    }
    server.start()
    return server
}

private fun awaitBotAccounts(
    url: String,
    username: String,
    password: String,
    botCount: Int,
) {
    while (true) {
        try {
            seedBotAccounts(url, username, password, FIRST_BOT_USER_ID, botCount)
            return
        } catch (e: SQLException) {
            System.err.println("bot accounts not seeded, retrying: ${e.message}")
            Thread.sleep(SEED_RETRY_INTERVAL_MS)
        }
    }
}

private class ZeroIntelligenceBot(
    private val userId: Long,
    private val midPrice: Long,
    private val priceBand: Long,
    private val random: SplittableRandom,
    registry: MeterRegistry,
) {
    private val placeSent = registry.counter("exchange.commands.sent", "type", "place")
    private val depositSent = registry.counter("exchange.commands.sent", "type", "deposit")
    private var nextClientOrderId = 1L

    fun run(producer: KafkaProducer<String, ByteArray>) {
        send(producer, DepositCommand(userId, 1, Asset.QUOTE, CASH_PER_BOT), depositSent)
        send(producer, DepositCommand(userId, 2, Asset.BASE, ASSET_PER_BOT), depositSent)
        while (!Thread.currentThread().isInterrupted) {
            send(producer, nextOrder(), placeSent)
            Thread.sleep(random.nextLong(50, 500))
        }
    }

    private fun nextOrder(): PlaceOrderCommand {
        val side = if (random.nextBoolean()) Side.BUY else Side.SELL
        val price = random.nextLong(midPrice - priceBand, midPrice + priceBand + 1)
        val quantity = random.nextLong(1, 11)
        return PlaceOrderCommand(userId, nextClientOrderId++, side, price, false, quantity, SelfTradePrevention.CANCEL_MAKER)
    }

    private fun send(
        producer: KafkaProducer<String, ByteArray>,
        command: Command,
        sent: Counter,
    ) {
        producer.send(ProducerRecord(Topics.COMMANDS, CommandCodec.encode(command)))
        sent.increment()
    }
}
