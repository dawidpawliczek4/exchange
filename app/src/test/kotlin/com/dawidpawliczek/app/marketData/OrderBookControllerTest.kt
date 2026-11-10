package com.dawidpawliczek.app.marketData

import com.dawidpawliczek.app.TestcontainersConfiguration
import com.dawidpawliczek.app.marketData.listener.OrderBookListener
import com.dawidpawliczek.app.marketData.service.OrderBook
import com.dawidpawliczek.app.marketData.service.OrderBookService
import com.dawidpawliczek.app.marketData.structures.OrderBookL2snapshot
import com.dawidpawliczek.app.marketData.structures.PriceLevel
import com.dawidpawliczek.contracts.Side
import com.dawidpawliczek.contracts.event.MarketEvent
import com.dawidpawliczek.contracts.event.MarketEventCodec
import com.dawidpawliczek.contracts.event.OrderAdded
import com.dawidpawliczek.contracts.event.OrderDeleted
import com.dawidpawliczek.contracts.event.TradeEvent
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.core.ParameterizedTypeReference
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.client.RestTestClient
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketSession
import org.springframework.web.socket.client.standard.StandardWebSocketClient
import org.springframework.web.socket.handler.TextWebSocketHandler
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class OrderBookControllerTest {
    @Autowired
    lateinit var client: RestTestClient

    @Autowired
    lateinit var orderBookService: OrderBookService

    @Autowired
    lateinit var listener: OrderBookListener

    @Autowired
    lateinit var mapper: ObjectMapper

    @LocalServerPort
    var port: Int = 0

    @BeforeEach
    fun reset() {
        orderBookService.reset()
    }

    @Nested
    inner class ParallelApplyGetSnapshot {
        @Test
        fun `readers see only states after a whole event`() {
            val events = stream(50_000)
            val reference = OrderBook()
            val expected = arrayOfNulls<OrderBookL2snapshot>(events.size + 1)
            expected[0] = reference.orderBookL2snapshot()
            events.forEach {
                reference.apply(it)
                expected[it.seq().toInt()] = reference.orderBookL2snapshot()
            }

            val service = OrderBookService()
            val start = CountDownLatch(1)
            val done = AtomicBoolean(false)
            val seen = ConcurrentHashMap.newKeySet<Long>()
            val pool = Executors.newFixedThreadPool(5)

            val writer =
                pool.submit {
                    start.await()
                    events.forEach(service::apply)
                    done.set(true)
                }
            val readers =
                (1..4).map {
                    pool.submit {
                        start.await()
                        while (!done.get()) {
                            val snapshot = service.orderBookL2snapshot()
                            assertEquals(expected[snapshot.seq.toInt()], snapshot)
                            seen += snapshot.seq
                        }
                    }
                }

            start.countDown()
            writer.get(30, TimeUnit.SECONDS)
            readers.forEach { it.get(30, TimeUnit.SECONDS) }
            pool.shutdown()

            assertTrue(seen.size > 100, "readers saw only ${seen.size} distinct states")
        }

        private fun stream(n: Int): List<MarketEvent> =
            (1L..n).map {
                OrderAdded(it, it, it, if (it % 2 == 0L) Side.BUY else Side.SELL, 10 + (it % 5), 1 + (it % 5))
            }
    }

    @Test
    fun `empty book`() {
        val expected = OrderBookL2snapshot(0, emptyList(), emptyList())
        val res = book()
        assertEquals(expected, res)
    }

    @Test
    fun `adds on both sides are aggregated and sorted`() {
        orderBookService.apply(OrderAdded(1, 1, 1, Side.BUY, 10, 25))
        orderBookService.apply(OrderAdded(2, 2, 2, Side.BUY, 11, 12))
        orderBookService.apply(OrderAdded(3, 3, 3, Side.BUY, 10, 5))
        orderBookService.apply(OrderAdded(4, 4, 4, Side.SELL, 14, 7))
        orderBookService.apply(OrderAdded(5, 5, 5, Side.SELL, 13, 3))
        orderBookService.apply(OrderAdded(6, 6, 6, Side.SELL, 14, 2))

        val expected =
            OrderBookL2snapshot(
                seq = 6,
                bids = listOf(PriceLevel(11, 12), PriceLevel(10, 30)),
                asks = listOf(PriceLevel(13, 3), PriceLevel(14, 9)),
            )
        assertEquals(expected, book())
    }

    @Test
    fun `a trade reduces the maker and removes an emptied level`() {
        orderBookService.apply(OrderAdded(1, 1, 1, Side.BUY, 11, 12))
        orderBookService.apply(OrderAdded(2, 2, 2, Side.BUY, 11, 13))
        orderBookService.apply(OrderAdded(3, 3, 3, Side.BUY, 10, 25))
        orderBookService.apply(OrderAdded(4, 4, 4, Side.SELL, 13, 8))
        orderBookService.apply(TradeEvent(5, 5, 1, 5, Side.SELL, 11, 12))
        orderBookService.apply(TradeEvent(6, 5, 2, 5, Side.SELL, 11, 5))
        orderBookService.apply(TradeEvent(7, 6, 4, 6, Side.BUY, 13, 8))

        val expected =
            OrderBookL2snapshot(
                seq = 7,
                bids = listOf(PriceLevel(11, 8), PriceLevel(10, 25)),
                asks = emptyList(),
            )
        assertEquals(expected, book())
    }

    @Test
    fun `a delete removes only its order and an emptied level`() {
        orderBookService.apply(OrderAdded(1, 1, 1, Side.BUY, 10, 5))
        orderBookService.apply(OrderAdded(2, 2, 2, Side.BUY, 10, 7))
        orderBookService.apply(OrderAdded(3, 3, 3, Side.SELL, 12, 9))
        orderBookService.apply(OrderDeleted(4, 4, 1))
        orderBookService.apply(TradeEvent(5, 5, 3, 4, Side.BUY, 12, 4))
        orderBookService.apply(OrderDeleted(6, 6, 3))
        orderBookService.apply(OrderAdded(7, 7, 5, Side.SELL, 11, 6))

        val expected =
            OrderBookL2snapshot(
                seq = 7,
                bids = listOf(PriceLevel(10, 7)),
                asks = listOf(PriceLevel(11, 6)),
            )
        assertEquals(expected, book())
    }

    @Test
    fun `pins the key sets of the book and a level`() {
        orderBookService.apply(OrderAdded(1, 1, 1, Side.BUY, 10, 5))
        orderBookService.apply(OrderAdded(2, 2, 2, Side.SELL, 12, 7))

        val book = json()

        assertEquals(setOf("seq", "bids", "asks"), keys(book))
        assertEquals(setOf("price", "quantity"), keys(book.get("bids").single()))
        assertEquals(setOf("price", "quantity"), keys(book.get("asks").single()))
    }

    @Test
    fun `a redelivered batch applies only its new events`() {
        val events =
            listOf(
                OrderAdded(1, 1, 1, Side.BUY, 10, 5),
                OrderAdded(2, 2, 2, Side.SELL, 12, 7),
                TradeEvent(3, 3, 1, 3, Side.SELL, 10, 2),
                OrderDeleted(4, 4, 2),
                OrderAdded(5, 5, 4, Side.SELL, 11, 6),
            )

        events.take(3).forEach(orderBookService::apply)
        events.forEach(orderBookService::apply)

        val expected =
            OrderBookL2snapshot(
                seq = 5,
                bids = listOf(PriceLevel(10, 3)),
                asks = listOf(PriceLevel(11, 6)),
            )
        assertEquals(expected, book())
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rejectedEvents")
    fun `a rejected event leaves the book unchanged`(
        case: String,
        accepted: List<MarketEvent>,
        rejected: MarketEvent,
    ) {
        accepted.forEach(orderBookService::apply)
        val before = book()

        assertFailsWith<IllegalStateException>(case) { orderBookService.apply(rejected) }
        assertEquals(before, book())

        val next = before.seq + 1
        orderBookService.apply(OrderAdded(next, next, 50, Side.SELL, 20, 1))
        assertEquals(next, book().seq)
    }

    @Test
    fun `a batch ends in one frame with the whole book`() {
        val frames = LinkedBlockingQueue<String>()
        val session = subscribe(frames)

        listener.onMessages(
            encoded(
                OrderAdded(1, 1, 1, Side.BUY, 10, 5),
                OrderAdded(2, 2, 2, Side.SELL, 12, 7),
                TradeEvent(3, 3, 1, 3, Side.SELL, 10, 2),
            ),
        )

        assertEquals(book(), nextFrame(frames))
        assertEquals(3, book().seq)
        assertEquals(null, frames.poll(200, TimeUnit.MILLISECONDS))
        session.close()
    }

    @Test
    fun `a rejected batch still pushes the book it reached`() {
        val frames = LinkedBlockingQueue<String>()
        val session = subscribe(frames)

        assertFailsWith<IllegalStateException> {
            listener.onMessages(encoded(OrderAdded(1, 1, 1, Side.BUY, 10, 5), OrderDeleted(2, 2, 9)))
        }

        assertEquals(OrderBookL2snapshot(1, listOf(PriceLevel(10, 5)), emptyList()), nextFrame(frames))
        session.close()
    }

    private fun subscribe(frames: LinkedBlockingQueue<String>): WebSocketSession =
        StandardWebSocketClient()
            .execute(
                object : TextWebSocketHandler() {
                    override fun handleTextMessage(
                        session: WebSocketSession,
                        message: TextMessage,
                    ) {
                        frames.add(message.payload)
                    }
                },
                "ws://localhost:$port/marketdata/book/stream",
            ).get(10, TimeUnit.SECONDS)

    private fun nextFrame(frames: LinkedBlockingQueue<String>): OrderBookL2snapshot {
        val json = frames.poll(10, TimeUnit.SECONDS)
        assertNotNull(json, "no book frame arrived within 10s")
        return mapper.readValue(json, OrderBookL2snapshot::class.java)
    }

    private fun encoded(vararg events: MarketEvent): List<ByteArray> = events.map(MarketEventCodec::encode)

    private fun book(): OrderBookL2snapshot =
        client
            .get()
            .uri("/marketdata/book")
            .exchange()
            .expectStatus()
            .isOk()
            .expectBody(object : ParameterizedTypeReference<OrderBookL2snapshot>() {})
            .returnResult()
            .responseBody!!

    private fun json(): JsonNode =
        client
            .get()
            .uri("/marketdata/book")
            .exchange()
            .expectStatus()
            .isOk()
            .expectBody(object : ParameterizedTypeReference<JsonNode>() {})
            .returnResult()
            .responseBody!!

    private fun keys(node: JsonNode): Set<String> = node.properties().map { it.key }.toSet()

    companion object {
        private val resting = listOf<MarketEvent>(OrderAdded(1, 1, 1, Side.BUY, 10, 5))

        @JvmStatic
        fun rejectedEvents(): List<Arguments> =
            listOf(
                Arguments.of("a gap in sequence numbers", emptyList<MarketEvent>(), OrderAdded(2, 2, 1, Side.BUY, 10, 5)),
                Arguments.of("a delete of an unknown order", emptyList<MarketEvent>(), OrderDeleted(1, 1, 9)),
                Arguments.of("a trade against an unknown maker", emptyList<MarketEvent>(), TradeEvent(1, 1, 9, 10, Side.SELL, 10, 5)),
                Arguments.of("an add of an order already in the book", resting, OrderAdded(2, 2, 1, Side.BUY, 10, 5)),
                Arguments.of("a trade larger than the maker", resting, TradeEvent(2, 2, 1, 2, Side.SELL, 10, 6)),
                Arguments.of("a trade at another price than the maker", resting, TradeEvent(2, 2, 1, 2, Side.SELL, 11, 5)),
                Arguments.of("a trade on the maker's own side", resting, TradeEvent(2, 2, 1, 2, Side.BUY, 10, 5)),
            )
    }
}
