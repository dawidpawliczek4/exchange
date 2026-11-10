package com.dawidpawliczek.app.marketData.controller

import com.dawidpawliczek.app.marketData.service.CandleQueryService
import com.dawidpawliczek.app.marketData.service.OrderBookService
import com.dawidpawliczek.app.marketData.structures.OrderBookL2snapshot
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/marketdata")
class OrderBookController(
    private val orderBookService: OrderBookService,
) {
    @GetMapping("/book")
    fun book(): OrderBookL2snapshot = orderBookService.orderBookL2snapshot()
}
