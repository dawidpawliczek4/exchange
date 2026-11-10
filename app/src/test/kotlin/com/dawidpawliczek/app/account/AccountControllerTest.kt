package com.dawidpawliczek.app.account

import com.dawidpawliczek.app.TestcontainersConfiguration
import com.dawidpawliczek.app.account.service.AccountProjectionService
import com.dawidpawliczek.app.account.structures.AccountOrder
import com.dawidpawliczek.app.account.structures.Balance
import com.dawidpawliczek.app.account.structures.Balances
import com.dawidpawliczek.app.account.structures.Deposit
import com.dawidpawliczek.app.account.structures.DepositStatus
import com.dawidpawliczek.app.account.structures.Fill
import com.dawidpawliczek.app.account.structures.OrderStatus
import com.dawidpawliczek.app.auth.JwtService
import com.dawidpawliczek.app.auth.user.User
import com.dawidpawliczek.contracts.Asset
import com.dawidpawliczek.contracts.Liquidity
import com.dawidpawliczek.contracts.RejectReason
import com.dawidpawliczek.contracts.Side
import com.dawidpawliczek.contracts.event.AccountEvent
import com.dawidpawliczek.contracts.event.BalanceChanged
import com.dawidpawliczek.contracts.event.CancelRejected
import com.dawidpawliczek.contracts.event.DepositAccepted
import com.dawidpawliczek.contracts.event.DepositRejected
import com.dawidpawliczek.contracts.event.OrderAccepted
import com.dawidpawliczek.contracts.event.OrderCancelled
import com.dawidpawliczek.contracts.event.OrderExpired
import com.dawidpawliczek.contracts.event.OrderFilled
import com.dawidpawliczek.contracts.event.OrderRejected
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.core.ParameterizedTypeReference
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.client.RestTestClient
import tools.jackson.databind.JsonNode
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AccountControllerTest {
    @Autowired
    lateinit var client: RestTestClient

    @Autowired
    lateinit var projection: AccountProjectionService

    @Autowired
    lateinit var jwtService: JwtService

    @Autowired
    lateinit var jdbc: JdbcTemplate

    private val alice = 7_000_001L
    private val bob = 7_000_002L
    private val stranger = 7_000_003L
    private val at = 1_756_900_000_000L

    @BeforeEach
    fun resetDatabase() {
        jdbc.execute("DELETE FROM users")
        listOf(alice, bob).forEach { jdbc.update("INSERT INTO users (id, created_at) VALUES (?, now())", it) }
    }

    @Nested
    inner class AccountBalances {
        @Test
        fun `show both assets as zero before any event`() {
            assertEquals(Balances(0, mapOf(Asset.QUOTE to Balance(0, 0), Asset.BASE to Balance(0, 0))), balances(alice))
        }

        @Test
        fun `show the amounts of the latest balance change`() {
            project(
                BalanceChanged(1, at, alice, Asset.QUOTE, 1_000, 0),
                BalanceChanged(2, at, alice, Asset.BASE, 50, 0),
                BalanceChanged(5, at, alice, Asset.QUOTE, 700, 300),
            )

            assertEquals(Balances(5, mapOf(Asset.QUOTE to Balance(700, 300), Asset.BASE to Balance(50, 0))), balances(alice))
        }

        @Test
        fun `ignore a redelivered older balance change`() {
            project(BalanceChanged(5, at, alice, Asset.QUOTE, 700, 300))
            project(BalanceChanged(1, at, alice, Asset.QUOTE, 1_000, 0))

            assertEquals(Balance(700, 300), balances(alice).balances[Asset.QUOTE])
        }

        @Test
        fun `stay private to their owner`() {
            project(BalanceChanged(1, at, alice, Asset.QUOTE, 1_000, 0))

            assertEquals(Balance(0, 0), balances(bob).balances[Asset.QUOTE])
        }

        @Test
        fun `refuse an event of a user that is not registered`() {
            assertFailsWith<DataIntegrityViolationException> {
                project(BalanceChanged(1, at, stranger, Asset.QUOTE, 1_000, 0))
            }
        }

        @Test
        fun `need a token`() {
            client
                .get()
                .uri("/account/balances")
                .exchange()
                .expectStatus()
                .isUnauthorized()
        }
    }

    @Nested
    inner class AccountDeposits {
        @Test
        fun `list accepted and rejected deposits newest first`() {
            project(
                DepositAccepted(1, at, alice, 11, Asset.QUOTE, 1_000),
                DepositRejected(3, at + 1, alice, 12, Asset.BASE, -5),
            )

            assertEquals(
                listOf(
                    Deposit(3, 12, Asset.BASE, -5, DepositStatus.REJECTED, at + 1),
                    Deposit(1, 11, Asset.QUOTE, 1_000, DepositStatus.ACCEPTED, at),
                ),
                deposits(alice),
            )
        }

        @Test
        fun `return every deposit that shares a client deposit id`() {
            project(
                DepositAccepted(1, at, alice, 11, Asset.QUOTE, 1_000),
                DepositAccepted(2, at, alice, 11, Asset.QUOTE, 1_000),
                DepositAccepted(3, at, alice, 12, Asset.QUOTE, 1_000),
            )

            assertEquals(listOf(2L, 1L), deposits(alice, "?clientDepositId=11").map { it.seq })
        }

        @Test
        fun `store a redelivered deposit once`() {
            val batch = arrayOf<AccountEvent>(DepositAccepted(1, at, alice, 11, Asset.QUOTE, 1_000))
            project(*batch)
            project(*batch)

            assertEquals(1, deposits(alice).size)
        }
    }

    @Nested
    inner class AccountOrders {
        @Test
        fun `open on acceptance with the order as placed`() {
            project(OrderAccepted(1, at, alice, 101, 9, Side.BUY, 100, false, 10))

            assertEquals(
                listOf(
                    AccountOrder(
                        seq = 1,
                        clientOrderId = 101,
                        orderId = 9,
                        side = Side.BUY,
                        market = false,
                        price = 100,
                        quantity = 10,
                        filledQuantity = 0,
                        status = OrderStatus.OPEN,
                        reason = null,
                        timestamp = at,
                        updatedAt = at,
                        fills = emptyList(),
                    ),
                ),
                orders(alice),
            )
        }

        @Test
        fun `fill partially and then completely`() {
            project(
                OrderAccepted(1, at, alice, 101, 9, Side.BUY, 100, false, 10),
                OrderFilled(2, at + 1, alice, 101, 9, Side.BUY, Liquidity.TAKER, 99, 4),
            )
            val partial = order(alice, 9)
            project(OrderFilled(6, at + 2, alice, 101, 9, Side.BUY, Liquidity.MAKER, 100, 6))
            val full = order(alice, 9)

            assertEquals(OrderStatus.PARTIALLY_FILLED, partial.status)
            assertEquals(4, partial.filledQuantity)
            assertEquals(OrderStatus.FILLED, full.status)
            assertEquals(10, full.filledQuantity)
            assertEquals(at + 2, full.updatedAt)
            assertEquals(
                listOf(Fill(2, Liquidity.TAKER, 99, 4, at + 1), Fill(6, Liquidity.MAKER, 100, 6, at + 2)),
                full.fills,
            )
        }

        @Test
        fun `keep the filled quantity when a batch is redelivered`() {
            val batch =
                arrayOf<AccountEvent>(
                    OrderAccepted(1, at, alice, 101, 9, Side.BUY, 100, false, 10),
                    OrderFilled(2, at, alice, 101, 9, Side.BUY, Liquidity.TAKER, 100, 4),
                    OrderFilled(3, at, alice, 101, 9, Side.BUY, Liquidity.TAKER, 100, 3),
                )
            project(*batch)
            project(*batch)

            val order = order(alice, 9)
            assertEquals(7, order.filledQuantity)
            assertEquals(OrderStatus.PARTIALLY_FILLED, order.status)
            assertEquals(2, order.fills.size)
        }

        @Test
        fun `cancel with the fills kept`() {
            project(
                OrderAccepted(1, at, alice, 101, 9, Side.SELL, 100, false, 10),
                OrderFilled(2, at, alice, 101, 9, Side.SELL, Liquidity.MAKER, 100, 4),
                OrderCancelled(3, at + 5, alice, 101, 9, 6),
            )

            val order = order(alice, 9)
            assertEquals(OrderStatus.CANCELLED, order.status)
            assertEquals(4, order.filledQuantity)
            assertEquals(at + 5, order.updatedAt)
        }

        @Test
        fun `expire the unfilled remainder of a market order`() {
            project(
                OrderAccepted(1, at, alice, 101, 9, Side.BUY, 0, true, 10),
                OrderFilled(2, at, alice, 101, 9, Side.BUY, Liquidity.TAKER, 100, 4),
                OrderExpired(3, at, alice, 101, 9, 6),
            )

            val order = order(alice, 9)
            assertEquals(OrderStatus.EXPIRED, order.status)
            assertEquals(true, order.market)
            assertEquals(4, order.filledQuantity)
        }

        @Test
        fun `record a rejection without an order id`() {
            project(OrderRejected(1, at, alice, 101, RejectReason.NSF))

            val order = orders(alice).single()
            assertEquals(OrderStatus.REJECTED, order.status)
            assertEquals(RejectReason.NSF, order.reason)
            assertEquals(null, order.orderId)
            assertEquals(null, order.side)
        }

        @Test
        fun `give a self trade one fill on each order`() {
            project(
                OrderAccepted(1, at, alice, 101, 9, Side.SELL, 100, false, 5),
                OrderAccepted(2, at, alice, 102, 10, Side.BUY, 100, false, 5),
                OrderFilled(3, at, alice, 101, 9, Side.SELL, Liquidity.MAKER, 100, 5),
                OrderFilled(4, at, alice, 102, 10, Side.BUY, Liquidity.TAKER, 100, 5),
            )

            assertEquals(listOf(Liquidity.MAKER), order(alice, 9).fills.map { it.liquidity })
            assertEquals(listOf(Liquidity.TAKER), order(alice, 10).fills.map { it.liquidity })
        }

        @Test
        fun `leave an order untouched when its cancel is rejected`() {
            project(
                OrderAccepted(1, at, alice, 101, 9, Side.BUY, 100, false, 10),
                CancelRejected(2, at, alice, 555),
            )

            assertEquals(OrderStatus.OPEN, order(alice, 9).status)
        }

        @Test
        fun `filter to the open ones`() {
            project(
                OrderAccepted(1, at, alice, 101, 9, Side.BUY, 100, false, 10),
                OrderAccepted(2, at, alice, 102, 10, Side.BUY, 100, false, 10),
                OrderAccepted(3, at, alice, 103, 11, Side.BUY, 100, false, 10),
                OrderFilled(4, at, alice, 102, 10, Side.BUY, Liquidity.MAKER, 100, 1),
                OrderCancelled(5, at, alice, 103, 11, 10),
                OrderRejected(6, at, alice, 104, RejectReason.INVALID_ORDER),
            )

            assertEquals(listOf(10L, 9L), orders(alice, "?open=true").map { it.orderId })
            assertEquals(4, orders(alice).size)
        }

        @Test
        fun `return the open order and the rejected duplicate for one client order id`() {
            project(
                OrderAccepted(1, at, alice, 101, 9, Side.BUY, 100, false, 10),
                OrderRejected(2, at, alice, 101, RejectReason.DUPLICATE_CLIENT_ORDER_ID),
                OrderAccepted(3, at, alice, 102, 10, Side.BUY, 100, false, 10),
            )

            assertEquals(
                listOf(OrderStatus.REJECTED, OrderStatus.OPEN),
                orders(alice, "?clientOrderId=101").map { it.status },
            )
        }

        @Test
        fun `answer 404 for an unknown order and for another user's order`() {
            project(OrderAccepted(1, at, alice, 101, 9, Side.BUY, 100, false, 10))

            for ((user, orderId) in listOf(alice to 77L, bob to 9L)) {
                client
                    .get()
                    .uri("/account/orders/$orderId")
                    .header("Authorization", "Bearer ${tokenFor(user)}")
                    .exchange()
                    .expectStatus()
                    .isNotFound()
                    .expectHeader()
                    .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            }
        }
    }

    @Nested
    inner class AccountJson {
        @Test
        fun `pins the key sets of balances, orders, fills and deposits`() {
            project(
                DepositAccepted(1, at, alice, 11, Asset.QUOTE, 1_000),
                BalanceChanged(2, at, alice, Asset.QUOTE, 1_000, 0),
                OrderAccepted(3, at, alice, 101, 9, Side.BUY, 100, false, 10),
                OrderFilled(4, at, alice, 101, 9, Side.BUY, Liquidity.TAKER, 100, 4),
            )

            val balances = json(alice, "/account/balances")
            val order = json(alice, "/account/orders").single()
            val deposit = json(alice, "/account/deposits").single()

            assertEquals(setOf("seq", "balances"), keys(balances))
            assertEquals(setOf("QUOTE", "BASE"), keys(balances.get("balances")))
            assertEquals(setOf("available", "reserved"), keys(balances.get("balances").get("QUOTE")))
            assertEquals(
                setOf(
                    "seq",
                    "clientOrderId",
                    "orderId",
                    "side",
                    "market",
                    "price",
                    "quantity",
                    "filledQuantity",
                    "status",
                    "reason",
                    "timestamp",
                    "updatedAt",
                    "fills",
                ),
                keys(order),
            )
            assertEquals(setOf("seq", "liquidity", "price", "quantity", "timestamp"), keys(order.get("fills").single()))
            assertEquals(setOf("seq", "clientDepositId", "asset", "quantity", "status", "timestamp"), keys(deposit))
        }
    }

    private fun project(vararg events: AccountEvent) = projection.project(events.toList())

    private fun balances(userId: Long): Balances = get(userId, "/account/balances", object : ParameterizedTypeReference<Balances>() {})

    private fun orders(
        userId: Long,
        query: String = "",
    ): List<AccountOrder> = get(userId, "/account/orders$query", object : ParameterizedTypeReference<List<AccountOrder>>() {})

    private fun order(
        userId: Long,
        orderId: Long,
    ): AccountOrder = get(userId, "/account/orders/$orderId", object : ParameterizedTypeReference<AccountOrder>() {})

    private fun deposits(
        userId: Long,
        query: String = "",
    ): List<Deposit> = get(userId, "/account/deposits$query", object : ParameterizedTypeReference<List<Deposit>>() {})

    private fun json(
        userId: Long,
        uri: String,
    ): JsonNode = get(userId, uri, object : ParameterizedTypeReference<JsonNode>() {})

    private fun keys(node: JsonNode): Set<String> = node.properties().map { it.key }.toSet()

    private fun <T : Any> get(
        userId: Long,
        uri: String,
        type: ParameterizedTypeReference<T>,
    ): T =
        client
            .get()
            .uri(uri)
            .header("Authorization", "Bearer ${tokenFor(userId)}")
            .exchange()
            .expectStatus()
            .isOk()
            .expectBody(type)
            .returnResult()
            .responseBody!!

    private fun tokenFor(userId: Long) = jwtService.issueAccessToken(User(id = userId))
}
