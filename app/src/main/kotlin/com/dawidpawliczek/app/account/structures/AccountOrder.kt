package com.dawidpawliczek.app.account.structures

import com.dawidpawliczek.contracts.Liquidity
import com.dawidpawliczek.contracts.RejectReason
import com.dawidpawliczek.contracts.Side
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "An order of the caller with its fills")
data class AccountOrder(
    @field:Schema(description = "Account stream sequence number of the event that created the order")
    val seq: Long,
    val clientOrderId: Long,
    @field:Schema(description = "Id the engine assigned; absent on a rejected order")
    val orderId: Long?,
    @field:Schema(description = "Absent on a rejected order")
    val side: Side?,
    @field:Schema(description = "True for a market order; absent on a rejected order")
    val market: Boolean?,
    @field:Schema(description = "Limit price in quote units per base unit; absent on a rejected order")
    val price: Long?,
    @field:Schema(description = "Quantity placed, in base units; absent on a rejected order")
    val quantity: Long?,
    @field:Schema(description = "Quantity filled so far, in base units")
    val filledQuantity: Long,
    @field:Schema(description = "An open or partially filled order is still in the book")
    val status: OrderStatus,
    @field:Schema(description = "Why the order was rejected; absent otherwise")
    val reason: RejectReason?,
    @field:Schema(description = "When the engine processed the order, in epoch milliseconds")
    val timestamp: Long,
    @field:Schema(description = "When the order last changed, in epoch milliseconds")
    val updatedAt: Long,
    val fills: List<Fill>,
)

@Schema(description = "One execution of an order")
data class Fill(
    @field:Schema(description = "Account stream sequence number of the fill")
    val seq: Long,
    @field:Schema(description = "Whether the order rested in the book or took from it")
    val liquidity: Liquidity,
    @field:Schema(description = "Execution price in quote units per base unit")
    val price: Long,
    @field:Schema(description = "Quantity executed, in base units")
    val quantity: Long,
    @field:Schema(description = "When the fill happened, in epoch milliseconds")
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
