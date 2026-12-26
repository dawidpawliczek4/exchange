package com.dawidpawliczek.app.command.structures

import com.dawidpawliczek.app.command.service.CommandService
import com.dawidpawliczek.contracts.Asset
import com.dawidpawliczek.contracts.SelfTradePrevention
import com.dawidpawliczek.contracts.Side
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "A limit or market order to place")
data class PlaceOrderRequest(
    val side: Side,
    @field:Schema(description = "Limit price in quote units per base unit; positive for a limit order, a market order may send 0")
    val price: Long,
    @field:Schema(description = "True for a market order, which fills against the book and never rests")
    val market: Boolean,
    @field:Schema(description = "Quantity in base units; positive")
    val quantity: Long,
    @field:Schema(description = "Caller's id for the order, positive and unique per user; a random one below 2^53 is assigned when absent")
    val clientOrderId: Long? = null,
    @field:Schema(
        description =
            "Self-trade prevention: CANCEL_MAKER cancels the resting order, " +
                "CANCEL_TAKER expires the incoming one, CANCEL_BOTH does both",
        defaultValue = "CANCEL_MAKER",
    )
    val selfTradePrevention: SelfTradePrevention = SelfTradePrevention.CANCEL_MAKER,
)

@Schema(description = "Acknowledgement of a place command")
data class PlaceOrderResponse(
    @field:Schema(description = "Client order id of the order, as sent or as assigned")
    val clientOrderId: Long,
)

@Schema(description = "A deposit of one asset")
data class DepositRequest(
    val asset: Asset,
    @field:Schema(description = "Amount in units of the asset; from 1 to ${CommandService.MAX_DEPOSIT}")
    val quantity: Long,
    @field:Schema(description = "Caller's id for the deposit, positive; a random one below 2^53 is assigned when absent")
    val clientDepositId: Long? = null,
)

@Schema(description = "Acknowledgement of a deposit command")
data class DepositResponse(
    @field:Schema(description = "Client deposit id of the deposit, as sent or as assigned")
    val clientDepositId: Long,
)
