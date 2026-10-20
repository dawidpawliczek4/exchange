package com.dawidpawliczek.app.command.adapter.inbound.dto

import com.dawidpawliczek.contracts.Side

data class PlaceOrderRequest(
    val side: Side,
    val price: Long,
    val market: Boolean,
    val quantity: Long,
    val clientOrderId: Long? = null,
)
