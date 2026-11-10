package com.dawidpawliczek.app.marketData.structures

data class PriceLevel(
    val price: Long,
    val quantity: Long,
)

data class OrderBookL2snapshot(
    val seq: Long,
    val bids: List<PriceLevel>,
    val asks: List<PriceLevel>,
)
