package com.dawidpawliczek.app.marketData.application.model

import com.dawidpawliczek.contracts.Side
import com.dawidpawliczek.contracts.event.MarketEvent
import com.dawidpawliczek.contracts.event.OrderAdded
import com.dawidpawliczek.contracts.event.OrderDeleted
import com.dawidpawliczek.contracts.event.TradeEvent

sealed interface MarketFrame {
    val type: String
    val seq: Long
    val timestamp: Long

    companion object {
        fun of(event: MarketEvent): MarketFrame =
            when (event) {
                is TradeEvent -> {
                    TradeFrame(
                        event.seq(),
                        event.timestamp(),
                        event.makerOrderId(),
                        event.takerOrderId(),
                        event.takerSide(),
                        event.price(),
                        event.quantity(),
                    )
                }

                is OrderAdded -> {
                    OrderAddedFrame(event.seq(), event.timestamp(), event.orderId(), event.side(), event.price(), event.quantity())
                }

                is OrderDeleted -> {
                    OrderDeletedFrame(event.seq(), event.timestamp(), event.orderId())
                }
            }
    }
}

data class TradeFrame(
    override val seq: Long,
    override val timestamp: Long,
    val makerOrderId: Long,
    val takerOrderId: Long,
    val takerSide: Side,
    val price: Long,
    val quantity: Long,
) : MarketFrame {
    override val type = "trade"
}

data class OrderAddedFrame(
    override val seq: Long,
    override val timestamp: Long,
    val orderId: Long,
    val side: Side,
    val price: Long,
    val quantity: Long,
) : MarketFrame {
    override val type = "orderAdded"
}

data class OrderDeletedFrame(
    override val seq: Long,
    override val timestamp: Long,
    val orderId: Long,
) : MarketFrame {
    override val type = "orderDeleted"
}
