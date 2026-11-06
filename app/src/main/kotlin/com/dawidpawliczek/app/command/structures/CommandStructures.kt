package com.dawidpawliczek.app.command.structures

import com.dawidpawliczek.contracts.Asset
import com.dawidpawliczek.contracts.Side

data class PlaceOrderRequest(
    val side: Side,
    val price: Long,
    val market: Boolean,
    val quantity: Long,
    val clientOrderId: Long? = null,
)

data class PlaceOrderResponse(
    val clientOrderId: Long,
)

data class DepositRequest(
    val asset: Asset,
    val quantity: Long,
    val clientDepositId: Long? = null,
)

data class DepositResponse(
    val clientDepositId: Long,
)
