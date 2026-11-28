package com.dawidpawliczek.app.marketData.structures

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "One price of one side of the book")
data class PriceLevel(
    @field:Schema(description = "Price in quote units per base unit")
    val price: Long,
    @field:Schema(description = "Summed quantity of the orders resting at the price, in base units")
    val quantity: Long,
)

@Schema(description = "Price levels of both sides of the book")
data class OrderBookL2snapshot(
    @field:Schema(description = "Market feed sequence number of the last event applied")
    val seq: Long,
    @field:Schema(description = "Buy levels, highest price first")
    val bids: List<PriceLevel>,
    @field:Schema(description = "Sell levels, lowest price first")
    val asks: List<PriceLevel>,
)
