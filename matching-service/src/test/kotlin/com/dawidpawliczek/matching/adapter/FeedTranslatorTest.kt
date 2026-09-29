package com.dawidpawliczek.matching.adapter

import com.dawidpawliczek.contracts.Asset
import com.dawidpawliczek.contracts.RejectReason
import com.dawidpawliczek.contracts.Side
import com.dawidpawliczek.contracts.event.CancelRejected
import com.dawidpawliczek.contracts.event.DepositAccepted
import com.dawidpawliczek.contracts.event.DepositRejected
import com.dawidpawliczek.contracts.event.OrderAccepted
import com.dawidpawliczek.contracts.event.OrderAdded
import com.dawidpawliczek.contracts.event.OrderDeleted
import com.dawidpawliczek.contracts.event.OrderRejected
import com.dawidpawliczek.contracts.event.TradeEvent
import com.dawidpawliczek.engine.fact.Accepted
import com.dawidpawliczek.engine.fact.CancelFailed
import com.dawidpawliczek.engine.fact.Cancelled
import com.dawidpawliczek.engine.fact.DepositFailed
import com.dawidpawliczek.engine.fact.Deposited
import com.dawidpawliczek.engine.fact.Matched
import com.dawidpawliczek.engine.fact.Rejected
import com.dawidpawliczek.engine.fact.Rested
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import com.dawidpawliczek.engine.fact.RejectReason as EngineRejectReason

class FeedTranslatorTest {
    private val ts = 1_000L

    @Test
    fun depositsGoToTheAccountStream() {
        val translated =
            FeedTranslator(0, 0).translate(ts, listOf(Deposited(7, Asset.QUOTE, 100), DepositFailed(7, Asset.BASE, -1)))

        assertTrue(translated.market.isEmpty())
        assertEquals(listOf(DepositAccepted(1, ts, 7, Asset.QUOTE), DepositRejected(2, ts, 7, Asset.BASE)), translated.account)
    }

    @Test
    fun acceptedPlaceWithMatchesSplitsAcrossStreams() {
        val translated =
            FeedTranslator(0, 0).translate(
                ts,
                listOf(
                    Accepted(3, 9, 42, Side.BUY, 101, false, 8),
                    Matched(1, 7, 3, 9, Side.BUY, 100, 5),
                    Matched(2, 8, 3, 9, Side.BUY, 101, 3),
                ),
            )

        assertEquals(listOf(OrderAccepted(1, ts, 9, 42, 3)), translated.account)
        assertEquals(
            listOf(TradeEvent(1, ts, 1, 3, Side.BUY, 100, 5), TradeEvent(2, ts, 2, 3, Side.BUY, 101, 3)),
            translated.market,
        )
    }

    @Test
    fun rejectionsMapTheirReason() {
        val translated =
            FeedTranslator(0, 0).translate(
                ts,
                listOf(Rejected(5, 77, EngineRejectReason.NSF), Rejected(5, 78, EngineRejectReason.DUPLICATE_CLIENT_ORDER_ID)),
            )

        assertEquals(
            listOf(
                OrderRejected(1, ts, 5, 77, RejectReason.NSF),
                OrderRejected(2, ts, 5, 78, RejectReason.DUPLICATE_CLIENT_ORDER_ID),
            ),
            translated.account,
        )
    }

    @Test
    fun successfulCancelIsPublicAndFailedCancelIsPrivate() {
        val translator = FeedTranslator(0, 0)

        val cancelled = translator.translate(ts, listOf(Cancelled(4, 9, 1, Side.SELL, 100, 5)))
        val failed = translator.translate(ts, listOf(CancelFailed(9, 2)))

        assertEquals(listOf(OrderDeleted(1, ts, 4)), cancelled.market)
        assertTrue(cancelled.account.isEmpty())
        assertTrue(failed.market.isEmpty())
        assertEquals(listOf(CancelRejected(1, ts, 9, 2)), failed.account)
    }

    @Test
    fun seqIsContiguousPerStreamAcrossCalls() {
        val translator = FeedTranslator(0, 0)

        translator.translate(ts, listOf(Deposited(7, Asset.QUOTE, 100), Deposited(9, Asset.BASE, 10)))
        translator.translate(ts, listOf(Accepted(0, 7, 1, Side.SELL, 100, false, 5)))
        val third =
            translator.translate(ts + 1, listOf(Accepted(1, 9, 1, Side.BUY, 100, false, 5), Matched(0, 7, 1, 9, Side.BUY, 100, 5)))

        assertEquals(listOf(4L), third.account.map { it.seq() })
        assertEquals(listOf(1L), third.market.map { it.seq() })
        assertEquals(ts + 1, third.market.single().timestamp())
    }

    @Test
    fun eventsAtOrBelowTheWatermarksAreDropped() {
        val translator = FeedTranslator(1, 2)

        val first =
            translator.translate(
                ts,
                listOf(
                    Deposited(7, Asset.QUOTE, 100),
                    Deposited(9, Asset.BASE, 10),
                    Accepted(0, 7, 1, Side.SELL, 100, false, 5),
                    Matched(9, 9, 0, 7, Side.SELL, 100, 5),
                ),
            )
        val second = translator.translate(ts, listOf(Cancelled(1, 9, 3, Side.BUY, 100, 1)))

        assertTrue(first.market.isEmpty())
        assertEquals(listOf(3L), first.account.map { it.seq() })
        assertEquals(listOf(OrderDeleted(2, ts, 1)), second.market)
    }

    @Test
    fun liveEventsAreNeverDroppedOnceRecoveryIsOver() {
        val translator = FeedTranslator(5, 5)
        translator.recovered()

        val translated = translator.translate(ts, listOf(Deposited(7, Asset.QUOTE, 100), Cancelled(1, 7, 1, Side.SELL, 100, 1)))

        assertEquals(listOf(1L), translated.account.map { it.seq() })
        assertEquals(listOf(1L), translated.market.map { it.seq() })
    }

    @Test
    fun restedRemainderIsAnnouncedAfterItsTrades() {
        val translated =
            FeedTranslator(0, 0).translate(
                ts,
                listOf(
                    Accepted(3, 9, 42, Side.BUY, 101, false, 8),
                    Matched(1, 7, 3, 9, Side.BUY, 100, 5),
                    Rested(3, 9, 42, Side.BUY, 101, 3),
                ),
            )

        assertEquals(
            listOf(TradeEvent(1, ts, 1, 3, Side.BUY, 100, 5), OrderAdded(2, ts, 3, Side.BUY, 101, 3)),
            translated.market,
        )
    }
}
