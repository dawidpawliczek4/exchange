package com.dawidpawliczek.app.marketData.controller

import com.dawidpawliczek.app.marketData.service.CandleQueryService
import com.dawidpawliczek.app.marketData.structures.Candle
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/marketdata")
class CandleController(
    private val candleQuery: CandleQueryService,
) {
    @GetMapping("/candles")
    fun candles(
        @RequestParam(required = false) from: Long?,
        @RequestParam(required = false) to: Long?,
    ): List<Candle> = candleQuery.candles(from, to)
}
