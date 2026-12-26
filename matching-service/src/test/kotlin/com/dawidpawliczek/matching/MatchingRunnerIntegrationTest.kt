package com.dawidpawliczek.matching

import com.dawidpawliczek.contracts.Asset
import com.dawidpawliczek.contracts.Liquidity
import com.dawidpawliczek.contracts.SelfTradePrevention
import com.dawidpawliczek.contracts.Side
import com.dawidpawliczek.contracts.command.DepositCommand
import com.dawidpawliczek.contracts.command.PlaceOrderCommand
import com.dawidpawliczek.contracts.event.BalanceChanged
import com.dawidpawliczek.contracts.event.DepositAccepted
import com.dawidpawliczek.contracts.event.OrderAccepted
import com.dawidpawliczek.contracts.event.OrderFilled
import com.dawidpawliczek.contracts.event.OrderRejected
import com.dawidpawliczek.engine.wire.SnapshotCodec
import com.dawidpawliczek.matching.adapter.FileSnapshotStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

class MatchingRunnerIntegrationTest : MatchingRunnerTestBase() {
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
        produceCommands(
            DepositCommand(1, 1, Asset.BASE, 10),
            PlaceOrderCommand(1, 77, Side.SELL, 100, false, 5, SelfTradePrevention.CANCEL_MAKER),
        )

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
}
