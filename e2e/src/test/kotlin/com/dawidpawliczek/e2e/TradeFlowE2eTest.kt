package com.dawidpawliczek.e2e

import com.dawidpawliczek.app.ExchangeApplication
import com.dawidpawliczek.app.auth.AuthTokens
import com.dawidpawliczek.app.auth.user.UserRepository
import com.dawidpawliczek.app.command.structures.PlaceOrderResponse
import com.dawidpawliczek.app.marketData.service.OrderBookService
import com.dawidpawliczek.app.marketData.service.TradeTapeService
import com.dawidpawliczek.app.marketData.structures.Candle
import com.dawidpawliczek.app.marketData.structures.OrderBookL2snapshot
import com.dawidpawliczek.app.marketData.structures.PriceLevel
import com.dawidpawliczek.contracts.Asset
import com.dawidpawliczek.contracts.event.MarketEvent
import com.dawidpawliczek.contracts.event.TradeEvent
import com.dawidpawliczek.matching.MatchingRunner
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.ArgumentMatchers.anyList
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.core.ParameterizedTypeReference
import org.springframework.http.MediaType
import org.springframework.kafka.config.KafkaListenerEndpointRegistry
import org.springframework.kafka.test.utils.ContainerTestUtils
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.web.servlet.client.RestTestClient
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketSession
import org.springframework.web.socket.client.standard.StandardWebSocketClient
import org.springframework.web.socket.handler.TextWebSocketHandler
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.kafka.KafkaContainer
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.nio.file.Path
import java.util.concurrent.BlockingQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@SpringBootTest(
    classes = [ExchangeApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
)
@AutoConfigureRestTestClient
@Testcontainers
class TradeFlowE2eTest {
    companion object {
        @Container
        @ServiceConnection
        @JvmStatic
        val postgres = PostgreSQLContainer(DockerImageName.parse("timescale/timescaledb:2.29.1-pg17").asCompatibleSubstituteFor("postgres"))

        @Container
        @JvmStatic
        val kafka = KafkaContainer(DockerImageName.parse("apache/kafka:4.3.1"))

        @DynamicPropertySource
        @JvmStatic
        fun kafkaProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.kafka.bootstrap-servers") { kafka.bootstrapServers }
            registry.add("exchange.projection.retry-interval-ms") { 50 }
        }
    }

    @Autowired
    lateinit var client: RestTestClient

    @Autowired
    lateinit var listenerRegistry: KafkaListenerEndpointRegistry

    @Autowired
    lateinit var mapper: ObjectMapper

    @Autowired
    lateinit var userRepository: UserRepository

    @Autowired
    lateinit var orderBook: OrderBookService

    @MockitoSpyBean
    lateinit var tradeTape: TradeTapeService

    @LocalServerPort
    var port: Int = 0

    @TempDir
    lateinit var dir: Path

    @BeforeEach
    fun resetProjections() {
        userRepository.deleteAll()
        orderBook.reset()
    }

    @Test
    fun tradeFlowsFromOrderToWebSocket() {
        MatchingRunner(kafka.bootstrapServers, dir).use { runner ->
            runner.start()

            val seller = register("seller@test.com").accessToken
            val buyer = register("buyer@test.com").accessToken
            seedFunds(seller)
            seedFunds(buyer)
            val messages = LinkedBlockingQueue<String>()
            val session =
                StandardWebSocketClient()
                    .execute(collector(messages), "ws://localhost:$port/marketdata/events/stream")
                    .get(10, TimeUnit.SECONDS)

            for (container in listenerRegistry.listenerContainers) {
                ContainerTestUtils.waitForAssignment(container, 1)
            }

            postOrder(seller, "SELL", 100, 5)
            postOrder(buyer, "BUY", 100, 5)

            val added = nextFrame(messages, "orderAdded")
            assertEquals(setOf("type", "seq", "timestamp", "orderId", "side", "price", "quantity"), keys(added))
            assertEquals(0L, added.get("orderId").asLong())
            assertEquals("SELL", added.get("side").asString())

            val trade = nextFrame(messages, "trade")
            assertEquals(0L, trade.get("makerOrderId").asLong())
            assertEquals(1L, trade.get("takerOrderId").asLong())
            assertEquals("BUY", trade.get("takerSide").asString())
            assertEquals(100L, trade.get("price").asLong())
            assertEquals(5L, trade.get("quantity").asLong())
            assertEquals(
                setOf("type", "seq", "timestamp", "makerOrderId", "takerOrderId", "takerSide", "price", "quantity"),
                keys(trade),
            )
            assertTrue(trade.get("seq").asLong() > added.get("seq").asLong())
            val timestamp = trade.get("timestamp").asLong()
            assertTrue(timestamp > 0)

            val candle = awaitCandle(timestamp)
            assertEquals(timestamp / 5_000 * 5_000, candle.bucketStart)
            assertEquals(100L, candle.open)
            assertEquals(100L, candle.close)
            assertEquals(5L, candle.volume)
            assertEquals(500L, candle.quoteVolume)
            assertEquals(1L, candle.tradeCount)

            for ((token, orderId, liquidity) in listOf(Triple(seller, 0L, "MAKER"), Triple(buyer, 1L, "TAKER"))) {
                val order =
                    awaitAccount(token, "/account/orders") { orders ->
                        orders.size() == 1 && orders.single().get("status").asString() == "FILLED"
                    }.single()
                assertEquals(orderId, order.get("orderId").asLong())
                assertEquals(
                    liquidity,
                    order
                        .get("fills")
                        .single()
                        .get("liquidity")
                        .asString(),
                )
            }

            awaitBook(OrderBookL2snapshot(seq = 2, bids = emptyList(), asks = emptyList()))

            session.close()
        }
    }

    @Test
    fun cancelsOrder() {
        MatchingRunner(kafka.bootstrapServers, dir).use { runner ->
            runner.start()

            val tokens = register()
            seedFunds(tokens.accessToken)

            val messages = LinkedBlockingQueue<String>()
            val session =
                StandardWebSocketClient()
                    .execute(collector(messages), "ws://localhost:$port/marketdata/events/stream")
                    .get(10, TimeUnit.SECONDS)

            val books = LinkedBlockingQueue<String>()
            val bookSession =
                StandardWebSocketClient()
                    .execute(collector(books), "ws://localhost:$port/marketdata/book/stream")
                    .get(10, TimeUnit.SECONDS)

            for (container in listenerRegistry.listenerContainers) {
                ContainerTestUtils.waitForAssignment(container, 1)
            }

            val clientOrderId = postOrder(tokens.accessToken, "SELL", 100, 5)
            cancelOrder(tokens.accessToken, clientOrderId)

            assertEquals(0L, nextFrame(messages, "orderAdded").get("orderId").asLong())
            val deleted = nextFrame(messages, "orderDeleted")
            assertEquals(0L, deleted.get("orderId").asLong())
            assertEquals(setOf("type", "seq", "timestamp", "orderId"), keys(deleted))
            assertTrue(deleted.get("timestamp").asLong() > 0)

            postOrder(tokens.accessToken, "BUY", 100, 5)
            assertEquals(1L, nextFrame(messages, "orderAdded").get("orderId").asLong())
            assertTrue(framesWithin(messages, 2).none { it.get("type").asString() == "trade" }, "cancelled order must not trade")

            val book = bookFrame(books, 3)
            assertEquals(setOf("seq", "bids", "asks"), keys(book))
            val bid = book.get("bids").single()
            assertEquals(setOf("price", "quantity"), keys(bid))
            assertEquals(100L, bid.get("price").asLong())
            assertEquals(5L, bid.get("quantity").asLong())
            assertTrue(book.get("asks").isEmpty)
            bookSession.close()

            val orders =
                awaitAccount(tokens.accessToken, "/account/orders") { orders ->
                    orders.toList().map { it.get("status").asString() } == listOf("OPEN", "CANCELLED")
                }
            assertEquals(listOf(1L, 0L), orders.toList().map { it.get("orderId").asLong() })
            val open = awaitAccount(tokens.accessToken, "/account/orders?open=true") { it.size() == 1 }
            assertEquals(1L, open.single().get("orderId").asLong())

            val balances =
                awaitAccount(tokens.accessToken, "/account/balances") {
                    val quote = it.get("balances").get("QUOTE")
                    val base = it.get("balances").get("BASE")
                    quote.get("reserved").asLong() == 500L && base.get("reserved").asLong() == 0L
                }.get("balances")
            assertEquals(999_500L, balances.get("QUOTE").get("available").asLong())
            assertEquals(1_000_000L, balances.get("BASE").get("available").asLong())

            awaitBook(OrderBookL2snapshot(seq = 3, bids = listOf(PriceLevel(100, 5)), asks = emptyList()))

            session.close()
        }
    }

    @Test
    fun neverTradesAUserWithThemselves() {
        MatchingRunner(kafka.bootstrapServers, dir).use { runner ->
            runner.start()

            val token = register().accessToken
            seedFunds(token)

            postOrder(token, "SELL", 100, 5)
            postOrder(token, "BUY", 100, 3, "CANCEL_TAKER")
            postOrder(token, "BUY", 100, 3, "CANCEL_BOTH")
            postOrder(token, "SELL", 100, 5)
            postOrder(token, "BUY", 100, 3)

            val orders =
                awaitAccount(token, "/account/orders") { orders ->
                    orders.toList().map { it.get("status").asString() } ==
                        listOf("OPEN", "CANCELLED", "EXPIRED", "EXPIRED", "CANCELLED")
                }
            assertTrue(orders.all { it.get("fills").isEmpty }, "a self-trade was filled: $orders")

            val balances =
                awaitAccount(token, "/account/balances") {
                    it
                        .get("balances")
                        .get("QUOTE")
                        .get("reserved")
                        .asLong() == 300L
                }.get("balances")
            assertEquals(999_700L, balances.get("QUOTE").get("available").asLong())
            assertEquals(1_000_000L, balances.get("BASE").get("available").asLong())
            assertEquals(0L, balances.get("BASE").get("reserved").asLong())

            awaitBook(OrderBookL2snapshot(seq = 5, bids = listOf(PriceLevel(100, 3)), asks = emptyList()))
        }
    }

    @Test
    fun retriesAFailedTapeBatchUntilItIsStored() {
        val failures = AtomicInteger(12)
        doAnswer { invocation ->
            val events = invocation.getArgument<List<MarketEvent>>(0)
            if (events.any { it is TradeEvent } && failures.getAndDecrement() > 0) {
                throw IllegalStateException("database unavailable")
            }
            invocation.callRealMethod()
        }.`when`(tradeTape).record(anyList())

        MatchingRunner(kafka.bootstrapServers, dir).use { runner ->
            runner.start()

            val seller = register("seller@test.com").accessToken
            val buyer = register("buyer@test.com").accessToken
            seedFunds(seller)
            seedFunds(buyer)
            val messages = LinkedBlockingQueue<String>()
            val session =
                StandardWebSocketClient()
                    .execute(collector(messages), "ws://localhost:$port/marketdata/events/stream")
                    .get(10, TimeUnit.SECONDS)

            for (container in listenerRegistry.listenerContainers) {
                ContainerTestUtils.waitForAssignment(container, 1)
            }

            postOrder(seller, "SELL", 250, 5)
            postOrder(buyer, "BUY", 250, 5)

            val timestamp = nextFrame(messages, "trade").get("timestamp").asLong()
            val candle = awaitCandle(timestamp) { it.high == 250L }
            assertEquals(250L, candle.high)
            assertTrue(failures.get() <= 0, "the tape batch failed fewer than 12 times")

            awaitBook(OrderBookL2snapshot(seq = 2, bids = emptyList(), asks = emptyList()))

            session.close()
        }
    }

    private fun keys(frame: JsonNode): Set<String> = frame.properties().map { it.key }.toSet()

    private fun register(email: String = "trader@test.com"): AuthTokens =
        client
            .post()
            .uri("/auth/credentials/register")
            .contentType(MediaType.APPLICATION_JSON)
            .body(mapOf("email" to email, "password" to "Test123!@"))
            .exchange()
            .expectStatus()
            .isOk()
            .expectBody(AuthTokens::class.java)
            .returnResult()
            .responseBody!!

    private fun awaitCandle(
        tradeTimestamp: Long,
        accept: (Candle) -> Boolean = { true },
    ): Candle {
        val bucketStart = tradeTimestamp / 5_000 * 5_000
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        while (true) {
            val candles =
                client
                    .get()
                    .uri("/marketdata/candles?from=$bucketStart&to=${bucketStart + 5_000}")
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody(object : ParameterizedTypeReference<List<Candle>>() {})
                    .returnResult()
                    .responseBody!!
            val candle = candles.singleOrNull()
            if (candle != null && accept(candle)) return candle
            assertTrue(System.nanoTime() < deadline, "no candle on /marketdata/candles within 30s")
            Thread.sleep(200)
        }
    }

    private fun awaitAccount(
        token: String,
        uri: String,
        accept: (JsonNode) -> Boolean,
    ): JsonNode {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        while (true) {
            val body =
                client
                    .get()
                    .uri(uri)
                    .header("Authorization", "Bearer $token")
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody(String::class.java)
                    .returnResult()
                    .responseBody!!
            val json = mapper.readTree(body)
            if (accept(json)) return json
            assertTrue(System.nanoTime() < deadline, "$uri did not reach the expected state within 30s: $body")
            Thread.sleep(200)
        }
    }

    private fun awaitBook(expected: OrderBookL2snapshot) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        while (true) {
            val book =
                client
                    .get()
                    .uri("/marketdata/book")
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody(OrderBookL2snapshot::class.java)
                    .returnResult()
                    .responseBody!!
            if (book == expected) return
            assertTrue(System.nanoTime() < deadline, "the book did not reach $expected within 30s: $book")
            Thread.sleep(200)
        }
    }

    private fun seedFunds(token: String) {
        for (asset in Asset.entries) {
            client
                .post()
                .uri("/deposit")
                .header("Authorization", "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .body(mapOf("asset" to asset.name, "quantity" to 1_000_000))
                .exchange()
                .expectStatus()
                .isAccepted()
        }
    }

    private fun cancelOrder(
        token: String,
        clientOrderId: Long,
    ) {
        client
            .delete()
            .uri("/order/$clientOrderId")
            .header("Authorization", "Bearer $token")
            .exchange()
            .expectStatus()
            .isAccepted()
    }

    private fun postOrder(
        token: String,
        side: String,
        price: Long,
        quantity: Long,
        selfTradePrevention: String = "CANCEL_MAKER",
    ): Long =
        client
            .post()
            .uri("/order")
            .header("Authorization", "Bearer $token")
            .contentType(MediaType.APPLICATION_JSON)
            .body(
                mapOf(
                    "side" to side,
                    "price" to price,
                    "market" to false,
                    "quantity" to quantity,
                    "selfTradePrevention" to selfTradePrevention,
                ),
            ).exchange()
            .expectStatus()
            .isAccepted()
            .expectBody(PlaceOrderResponse::class.java)
            .returnResult()
            .responseBody!!
            .clientOrderId

    private fun nextFrame(
        messages: BlockingQueue<String>,
        type: String,
    ): JsonNode {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        while (true) {
            val json = messages.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
            assertNotNull(json, "no $type frame arrived on the event stream within 30s")
            val frame = mapper.readTree(json)
            if (frame.get("type").asString() == type) return frame
        }
    }

    private fun bookFrame(
        books: BlockingQueue<String>,
        seq: Long,
    ): JsonNode {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        while (true) {
            val json = books.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
            assertNotNull(json, "no book frame with seq $seq arrived within 30s")
            val frame = mapper.readTree(json)
            if (frame.get("seq").asLong() == seq) return frame
        }
    }

    private fun framesWithin(
        messages: BlockingQueue<String>,
        seconds: Long,
    ): List<JsonNode> {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
        val frames = mutableListOf<JsonNode>()
        while (true) {
            val json = messages.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS) ?: return frames
            frames.add(mapper.readTree(json))
        }
    }

    private fun collector(messages: BlockingQueue<String>) =
        object : TextWebSocketHandler() {
            override fun handleTextMessage(
                session: WebSocketSession,
                message: TextMessage,
            ) {
                messages.add(message.payload)
            }
        }
}
