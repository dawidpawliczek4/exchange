package com.dawidpawliczek.matching.adapter

import com.dawidpawliczek.contracts.Liquidity
import com.dawidpawliczek.contracts.RejectReason
import com.dawidpawliczek.contracts.Side
import com.dawidpawliczek.contracts.event.AccountEvent
import com.dawidpawliczek.contracts.event.BalanceChanged
import com.dawidpawliczek.contracts.event.CancelRejected
import com.dawidpawliczek.contracts.event.DepositAccepted
import com.dawidpawliczek.contracts.event.DepositRejected
import com.dawidpawliczek.contracts.event.MarketEvent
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
import com.dawidpawliczek.engine.fact.Fact
import com.dawidpawliczek.engine.fact.Matched
import com.dawidpawliczek.engine.fact.Rejected
import com.dawidpawliczek.engine.fact.Rested
import java.nio.ByteBuffer
import com.dawidpawliczek.engine.fact.BalanceChanged as BalanceChangedFact
import com.dawidpawliczek.engine.fact.RejectReason as EngineRejectReason

class FeedTranslator(
    private val publishedMarketSeq: Long,
    private val publishedAccountSeq: Long,
) {
    private var marketSeq = 0L
    private var accountSeq = 0L
    private var recovering = true

    data class Translated(
        val market: List<MarketEvent>,
        val account: List<AccountEvent>,
    )

    fun translate(
        timestamp: Long,
        facts: List<Fact>,
    ): Translated {
        val market = ArrayList<MarketEvent>()
        val account = ArrayList<AccountEvent>()
        for (fact in facts) {
            when (fact) {
                is Deposited -> {
                    account +=
                        DepositAccepted(
                            ++accountSeq,
                            timestamp,
                            fact.userId(),
                            fact.clientDepositId(),
                            fact.asset(),
                            fact.quantity(),
                        )
                }

                is DepositFailed -> {
                    account +=
                        DepositRejected(
                            ++accountSeq,
                            timestamp,
                            fact.userId(),
                            fact.clientDepositId(),
                            fact.asset(),
                            fact.quantity(),
                        )
                }

                is Accepted -> {
                    account +=
                        OrderAccepted(
                            ++accountSeq,
                            timestamp,
                            fact.userId(),
                            fact.clientOrderId(),
                            fact.orderId(),
                            fact.side(),
                            fact.price(),
                            fact.market(),
                            fact.quantity(),
                        )
                }

                is Rejected -> {
                    account +=
                        OrderRejected(++accountSeq, timestamp, fact.userId(), fact.clientOrderId(), reason(fact.reason()))
                }

                is CancelFailed -> {
                    account += CancelRejected(++accountSeq, timestamp, fact.userId(), fact.clientOrderId())
                }

                is Matched -> {
                    market +=
                        TradeEvent(
                            ++marketSeq,
                            timestamp,
                            fact.makerOrderId(),
                            fact.takerOrderId(),
                            fact.takerSide(),
                            fact.price(),
                            fact.quantity(),
                        )
                    account +=
                        OrderFilled(
                            ++accountSeq,
                            timestamp,
                            fact.makerUserId(),
                            fact.makerClientOrderId(),
                            fact.makerOrderId(),
                            opposite(fact.takerSide()),
                            Liquidity.MAKER,
                            fact.price(),
                            fact.quantity(),
                        )
                    account +=
                        OrderFilled(
                            ++accountSeq,
                            timestamp,
                            fact.takerUserId(),
                            fact.takerClientOrderId(),
                            fact.takerOrderId(),
                            fact.takerSide(),
                            Liquidity.TAKER,
                            fact.price(),
                            fact.quantity(),
                        )
                }

                is Rested -> {
                    market +=
                        OrderAdded(++marketSeq, timestamp, fact.orderId(), fact.side(), fact.price(), fact.remainingQuantity())
                }

                is Expired -> {
                    account +=
                        OrderExpired(
                            ++accountSeq,
                            timestamp,
                            fact.userId(),
                            fact.clientOrderId(),
                            fact.orderId(),
                            fact.remainingQuantity(),
                        )
                }

                is BalanceChangedFact -> {
                    account += BalanceChanged(++accountSeq, timestamp, fact.userId(), fact.asset(), fact.available(), fact.reserved())
                }

                is Cancelled -> {
                    market += OrderDeleted(++marketSeq, timestamp, fact.orderId())
                    account +=
                        OrderCancelled(
                            ++accountSeq,
                            timestamp,
                            fact.userId(),
                            fact.clientOrderId(),
                            fact.orderId(),
                            fact.remainingQuantity(),
                        )
                }
            }
        }
        if (!recovering) return Translated(market, account)
        return Translated(
            market.filter { it.seq() > publishedMarketSeq },
            account.filter { it.seq() > publishedAccountSeq },
        )
    }

    fun recovered() {
        recovering = false
    }

    private fun opposite(side: Side): Side = if (side == Side.BUY) Side.SELL else Side.BUY

    private fun reason(reason: EngineRejectReason): RejectReason =
        when (reason) {
            EngineRejectReason.NSF -> RejectReason.NSF
            EngineRejectReason.DUPLICATE_CLIENT_ORDER_ID -> RejectReason.DUPLICATE_CLIENT_ORDER_ID
            EngineRejectReason.INVALID_ORDER -> RejectReason.INVALID_ORDER
        }

    fun snapshotState(): ByteArray =
        ByteBuffer
            .allocate(STATE_SIZE)
            .putLong(marketSeq)
            .putLong(accountSeq)
            .array()

    fun restoreState(state: ByteArray) {
        check(state.size == STATE_SIZE) { "feed state holds ${state.size} bytes, expected $STATE_SIZE" }
        val buffer = ByteBuffer.wrap(state)
        val market = buffer.getLong()
        val account = buffer.getLong()
        check(market <= publishedMarketSeq) {
            "snapshot is at market sequence $market, the topic ends at $publishedMarketSeq"
        }
        check(account <= publishedAccountSeq) {
            "snapshot is at account sequence $account, the topic ends at $publishedAccountSeq"
        }
        marketSeq = market
        accountSeq = account
    }

    private companion object {
        const val STATE_SIZE = 16
    }
}
