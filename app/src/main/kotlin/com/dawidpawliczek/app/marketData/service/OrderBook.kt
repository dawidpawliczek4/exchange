package com.dawidpawliczek.app.marketData.service

import com.dawidpawliczek.app.marketData.structures.OrderBookL2snapshot
import com.dawidpawliczek.app.marketData.structures.PriceLevel
import com.dawidpawliczek.contracts.Side
import com.dawidpawliczek.contracts.event.MarketEvent
import com.dawidpawliczek.contracts.event.OrderAdded
import com.dawidpawliczek.contracts.event.OrderDeleted
import com.dawidpawliczek.contracts.event.TradeEvent
import java.util.ArrayDeque
import java.util.Deque
import java.util.NavigableMap
import java.util.TreeMap

private data class Order(
    val id: Long,
    val side: Side,
    val price: Long,
    var quantity: Long,
)

class OrderBook {
    private val bids: NavigableMap<Long, Deque<Order>> = TreeMap(Comparator.reverseOrder())
    private val asks: NavigableMap<Long, Deque<Order>> = TreeMap()
    private val orders = HashMap<Long, Order>()
    private var seq = 0L

    fun apply(event: MarketEvent) {
        if (event.seq() <= seq) return
        check(event.seq() == seq + 1) {
            "market feed gap: expected seq ${seq + 1}, got ${event.seq()}; the book needs the whole topic"
        }

        when (event) {
            is OrderAdded -> {
                check(event.orderId !in orders) { "seq ${event.seq()}: added order ${event.orderId} is already in the book" }

                val order = Order(event.orderId, event.side, event.price, event.quantity)
                orders[order.id] = order
                side(order.side).computeIfAbsent(order.price) { ArrayDeque() }.addLast(order)
            }

            is OrderDeleted -> {
                remove(resting(event, event.orderId))
            }

            is TradeEvent -> {
                val maker = resting(event, event.makerOrderId)

                check(maker.side != event.takerSide && maker.price == event.price) {
                    "seq ${event.seq()}: trade at ${event.price} against ${event.takerSide} taker " +
                        "does not match maker ${maker.id} resting ${maker.side} at ${maker.price}"
                }
                check(event.quantity <= maker.quantity) {
                    "seq ${event.seq()}: trade of ${event.quantity} exceeds maker ${maker.id} quantity ${maker.quantity}"
                }

                maker.quantity -= event.quantity
                if (maker.quantity == 0L) remove(maker)
            }
        }
        seq = event.seq()
    }

    private fun side(side: Side) = if (side == Side.BUY) bids else asks

    private fun resting(
        event: MarketEvent,
        orderId: Long,
    ): Order =
        checkNotNull(orders[orderId]) {
            "seq ${event.seq()}: ${event.javaClass.simpleName} names order $orderId, which is not in the book"
        }

    private fun remove(order: Order) {
        orders.remove(order.id)
        val book = side(order.side)
        val level = book.getValue(order.price)
        level.remove(order)
        if (level.isEmpty()) book.remove(order.price)
    }

    fun orderBookL2snapshot() =
        OrderBookL2snapshot(
            seq = seq,
            bids = bids.entries.map { (k, v) -> PriceLevel(k, v.sumOf { it.quantity }) },
            asks = asks.entries.map { (k, v) -> PriceLevel(k, v.sumOf { it.quantity }) },
        )
}
