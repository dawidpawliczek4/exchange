package com.dawidpawliczek.app.marketData.structures

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "Trades of one five-second bucket; prices in quote units per base unit")
data class Candle(
    @field:Schema(description = "Start of the bucket in epoch milliseconds")
    val bucketStart: Long,
    val open: Long,
    val high: Long,
    val low: Long,
    val close: Long,
    @field:Schema(description = "Traded quantity in base units")
    val volume: Long,
    @field:Schema(description = "Traded value in quote units: the sum of price times quantity")
    val quoteVolume: Long,
    val tradeCount: Long,
)
