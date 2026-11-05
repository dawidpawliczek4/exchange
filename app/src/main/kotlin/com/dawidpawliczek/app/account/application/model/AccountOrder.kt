package com.dawidpawliczek.app.account.application.model

import com.dawidpawliczek.contracts.Liquidity
import com.dawidpawliczek.contracts.RejectReason
import com.dawidpawliczek.contracts.Side

data class AccountOrder(
    val seq: Long,
    val clientOrderId: Long,
    val orderId: Long?,
    val side: Side?,
    val market: Boolean?,
    val price: Long?,
    val quantity: Long?,
    val filledQuantity: Long,
    val status: OrderStatus,
    val reason: RejectReason?,
    val timestamp: Long,
    val updatedAt: Long,
    val fills: List<Fill>,
)

data class Fill(
    val seq: Long,
    val liquidity: Liquidity,
    val price: Long,
    val quantity: Long,
    val timestamp: Long,
)

enum class OrderStatus {
    OPEN,
    PARTIALLY_FILLED,
    FILLED,
    CANCELLED,
    EXPIRED,
    REJECTED,
}
