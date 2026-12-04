package com.dawidpawliczek.matching.adapter

import com.dawidpawliczek.contracts.Asset
import com.dawidpawliczek.contracts.Liquidity
import com.dawidpawliczek.contracts.RejectReason
import com.dawidpawliczek.contracts.Side
import com.dawidpawliczek.contracts.event.BalanceChanged
import com.dawidpawliczek.contracts.event.CancelRejected
import com.dawidpawliczek.contracts.event.DepositAccepted
import com.dawidpawliczek.contracts.event.DepositRejected
import com.dawidpawliczek.contracts.event.OrderAccepted
import com.dawidpawliczek.contracts.event.OrderAdded
import com.dawidpawliczek.contracts.event.OrderCancelled
import com.dawidpawliczek.contracts.event.OrderDeleted
import com.dawidpawliczek.contracts.event.OrderExpired
import com.dawidpawliczek.contracts.event.OrderFilled
import com.dawidpawliczek.contracts.event.OrderRejected
import com.dawidpawliczek.contracts.event.TradeEvent
import com.dawidpawliczek.engine.fact.Accepted
import com.dawidpawliczek.engine.fact.CancelFailed
import com.dawidpawliczek.engine.fact.Cancelled
import com.dawidpawliczek.engine.fact.DepositFailed
import com.dawidpawliczek.engine.fact.Deposited
import com.dawidpawliczek.engine.fact.Expired
import com.dawidpawliczek.engine.fact.Matched
import com.dawidpawliczek.engine.fact.Rejected
import com.dawidpawliczek.engine.fact.Rested
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import com.dawidpawliczek.engine.fact.BalanceChanged as BalanceChangedFact
import com.dawidpawliczek.engine.fact.RejectReason as EngineRejectReason

class FeedTranslatorTest {
    private val ts = 1_000L

    @Test
    fun depositsGoToTheAccountStreamWithTheirClientDepositIdAndQuantity() {
        val translated =
            FeedTranslator(0, 0).translate(ts, listOf(Deposited(7, 31, Asset.QUOTE, 100), DepositFailed(7, 32, Asset.BASE, -1)))

        assertTrue(translated.market.isEmpty())
        assertEquals(
            listOf(DepositAccepted(1, ts, 7, 31, Asset.QUOTE, 100), DepositRejected(2, ts, 7, 32, Asset.BASE, -1)),
            translated.account,
        )
    }

    @Test
    fun acceptedDescribesTheWholeOrder() {
        val translated = FeedTranslator(0, 0).translate(ts, listOf(Accepted(3, 9, 42, Side.SELL, 0, true, 8)))

        assertEquals(listOf(OrderAccepted(1, ts, 9, 42, 3, Side.SELL, 0, true, 8)), translated.account)
    }

    @Test
    fun everyMatchIsOnePublicTradeAndTwoPrivateFillsMakerFirst() {
        val translated =
            FeedTranslator(0, 0).translate(
                ts,
                listOf(
                    Accepted(3, 9, 42, Side.BUY, 101, false, 8),
                    Matched(1, 7, 11, 3, 9, 42, Side.BUY, 100, 5),
                    Matched(2, 8, 12, 3, 9, 42, Side.BUY, 101, 3),
                ),
            )

        assertEquals(
            listOf(TradeEvent(1, ts, 1, 3, Side.BUY, 100, 5), TradeEvent(2, ts, 2, 3, Side.BUY, 101, 3)),
            translated.market,
        )
        assertEquals(
            listOf(
                OrderAccepted(1, ts, 9, 42, 3, Side.BUY, 101, false, 8),
                OrderFilled(2, ts, 7, 11, 1, Side.SELL, Liquidity.MAKER, 100, 5),
                OrderFilled(3, ts, 9, 42, 3, Side.BUY, Liquidity.TAKER, 100, 5),
                OrderFilled(4, ts, 8, 12, 2, Side.SELL, Liquidity.MAKER, 101, 3),
                OrderFilled(5, ts, 9, 42, 3, Side.BUY, Liquidity.TAKER, 101, 3),
            ),
            translated.account,
        )
    }

    @Test
    fun selfTradeFillsTheSameUserTwice() {
        val translated = FeedTranslator(0, 0).translate(ts, listOf(Matched(0, 7, 1, 1, 7, 2, Side.SELL, 100, 4)))

        assertEquals(
            listOf(
                OrderFilled(1, ts, 7, 1, 0, Side.BUY, Liquidity.MAKER, 100, 4),
                OrderFilled(2, ts, 7, 2, 1, Side.SELL, Liquidity.TAKER, 100, 4),
            ),
            translated.account,
        )
    }

    @Test
    fun rejectionsMapTheirReason() {
        val translated =
            FeedTranslator(0, 0).translate(
                ts,
                listOf(
                    Rejected(5, 77, EngineRejectReason.NSF),
                    Rejected(5, 78, EngineRejectReason.DUPLICATE_CLIENT_ORDER_ID),
                    Rejected(5, 79, EngineRejectReason.INVALID_ORDER),
                ),
            )

        assertEquals(
            listOf(
                OrderRejected(1, ts, 5, 77, RejectReason.NSF),
                OrderRejected(2, ts, 5, 78, RejectReason.DUPLICATE_CLIENT_ORDER_ID),
                OrderRejected(3, ts, 5, 79, RejectReason.INVALID_ORDER),
            ),
            translated.account,
        )
    }

    @Test
    fun successfulCancelGoesToBothStreamsAndFailedCancelIsPrivate() {
        val translator = FeedTranslator(0, 0)

        val cancelled = translator.translate(ts, listOf(Cancelled(4, 9, 1, Side.SELL, 100, 5)))
        val failed = translator.translate(ts, listOf(CancelFailed(9, 2)))

        assertEquals(listOf(OrderDeleted(1, ts, 4)), cancelled.market)
        assertEquals(listOf(OrderCancelled(1, ts, 9, 1, 4, 5)), cancelled.account)
        assertTrue(failed.market.isEmpty())
        assertEquals(listOf(CancelRejected(2, ts, 9, 2)), failed.account)
    }

    @Test
    fun seqIsContiguousPerStreamAcrossCalls() {
        val translator = FeedTranslator(0, 0)

        translator.translate(ts, listOf(Deposited(7, 1, Asset.QUOTE, 100), Deposited(9, 1, Asset.BASE, 10)))
        translator.translate(ts, listOf(Accepted(0, 7, 1, Side.SELL, 100, false, 5)))
        val third =
            translator.translate(
                ts + 1,
                listOf(Accepted(1, 9, 1, Side.BUY, 100, false, 5), Matched(0, 7, 1, 1, 9, 1, Side.BUY, 100, 5)),
            )

        assertEquals(listOf(4L, 5L, 6L), third.account.map { it.seq() })
        assertEquals(listOf(1L), third.market.map { it.seq() })
        assertEquals(ts + 1, third.market.single().timestamp())
    }

    @Test
    fun eventsAtOrBelowTheWatermarksAreDropped() {
        val translator = FeedTranslator(1, 4)

        val first =
            translator.translate(
                ts,
                listOf(
                    Deposited(7, 1, Asset.QUOTE, 100),
                    Deposited(9, 1, Asset.BASE, 10),
                    Accepted(0, 7, 1, Side.SELL, 100, false, 5),
                    Matched(9, 9, 3, 0, 7, 1, Side.SELL, 100, 5),
                ),
            )
        val second = translator.translate(ts, listOf(Cancelled(1, 9, 3, Side.BUY, 100, 1)))

        assertTrue(first.market.isEmpty())
        assertEquals(listOf(5L), first.account.map { it.seq() })
        assertEquals(listOf(OrderDeleted(2, ts, 1)), second.market)
        assertEquals(listOf(OrderCancelled(6, ts, 9, 3, 1, 1)), second.account)
    }

    @Test
    fun liveEventsAreNeverDroppedOnceRecoveryIsOver() {
        val translator = FeedTranslator(5, 5)
        translator.recovered()

        val translated = translator.translate(ts, listOf(Deposited(7, 1, Asset.QUOTE, 100), Cancelled(1, 7, 1, Side.SELL, 100, 1)))

        assertEquals(listOf(1L, 2L), translated.account.map { it.seq() })
        assertEquals(listOf(1L), translated.market.map { it.seq() })
    }

    @Test
    fun restedRemainderIsAnnouncedAfterItsTrades() {
        val translated =
            FeedTranslator(0, 0).translate(
                ts,
                listOf(
                    Accepted(3, 9, 42, Side.BUY, 101, false, 8),
                    Matched(1, 7, 11, 3, 9, 42, Side.BUY, 100, 5),
                    Rested(3, 9, 42, Side.BUY, 101, 3),
                ),
            )

        assertEquals(
            listOf(TradeEvent(1, ts, 1, 3, Side.BUY, 100, 5), OrderAdded(2, ts, 3, Side.BUY, 101, 3)),
            translated.market,
        )
    }

    @Test
    fun expiredRemainderAndBalancesArePrivate() {
        val translated =
            FeedTranslator(0, 0).translate(
                ts,
                listOf(
                    Accepted(3, 9, 42, Side.SELL, 0, true, 8),
                    Matched(1, 7, 11, 3, 9, 42, Side.SELL, 100, 5),
                    Expired(3, 9, 42, Side.SELL, 3),
                    BalanceChangedFact(9, Asset.BASE, 995, 100),
                    BalanceChangedFact(7, Asset.BASE, 1005, 105),
                    BalanceChangedFact(9, Asset.QUOTE, 1500, 9920),
                ),
            )

        assertEquals(listOf(TradeEvent(1, ts, 1, 3, Side.SELL, 100, 5)), translated.market)
        assertEquals(
            listOf(
                OrderExpired(4, ts, 9, 42, 3, 3),
                BalanceChanged(5, ts, 9, Asset.BASE, 995, 100),
                BalanceChanged(6, ts, 7, Asset.BASE, 1005, 105),
                BalanceChanged(7, ts, 9, Asset.QUOTE, 1500, 9920),
            ),
            translated.account.drop(3),
        )
    }

    @Test
    fun snapshotStateHoldsBothSequenceNumbers() {
        val translator = FeedTranslator(0, 0)
        translator.translate(ts, listOf(Matched(1, 7, 11, 3, 9, 42, Side.BUY, 100, 5)))

        val state = ByteBuffer.wrap(translator.snapshotState())

        assertEquals(16, state.remaining())
        assertEquals(1L, state.getLong())
        assertEquals(2L, state.getLong())
    }

    @Test
    fun restoredStateContinuesBothSequences() {
        val source = FeedTranslator(0, 0)
        source.translate(ts, listOf(Matched(1, 7, 11, 3, 9, 42, Side.BUY, 100, 5)))
        val restored = FeedTranslator(1, 2)

        restored.restoreState(source.snapshotState())
        val translated = restored.translate(ts, listOf(Cancelled(4, 9, 43, Side.SELL, 100, 3)))

        assertEquals(listOf(OrderDeleted(2, ts, 4)), translated.market)
        assertEquals(listOf(OrderCancelled(3, ts, 9, 43, 4, 3)), translated.account)
    }

    @Test
    fun restoredTranslatorStillDropsWhatTheTopicsHold() {
        val source = FeedTranslator(0, 0)
        source.translate(ts, listOf(Matched(1, 7, 11, 3, 9, 42, Side.BUY, 100, 5)))
        val restored = FeedTranslator(2, 3)
        restored.restoreState(source.snapshotState())

        val first = restored.translate(ts, listOf(Cancelled(4, 9, 43, Side.SELL, 100, 3)))
        val second = restored.translate(ts, listOf(Cancelled(5, 9, 44, Side.SELL, 100, 3)))

        assertTrue(first.market.isEmpty())
        assertTrue(first.account.isEmpty())
        assertEquals(listOf(OrderDeleted(3, ts, 5)), second.market)
        assertEquals(listOf(OrderCancelled(4, ts, 9, 44, 5, 3)), second.account)
    }

    @Test
    fun stateOfTheWrongSizeIsRefused() {
        assertThrows(IllegalStateException::class.java) { FeedTranslator(0, 0).restoreState(ByteArray(8)) }
    }

    @Test
    fun stateAheadOfATopicIsRefused() {
        val source = FeedTranslator(0, 0)
        source.translate(ts, listOf(Matched(1, 7, 11, 3, 9, 42, Side.BUY, 100, 5)))
        val state = source.snapshotState()

        assertThrows(IllegalStateException::class.java) { FeedTranslator(0, 2).restoreState(state) }
        assertThrows(IllegalStateException::class.java) { FeedTranslator(1, 1).restoreState(state) }
    }
}
