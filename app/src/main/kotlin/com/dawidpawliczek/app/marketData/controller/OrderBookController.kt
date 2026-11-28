package com.dawidpawliczek.app.marketData.controller

import com.dawidpawliczek.app.marketData.service.CandleQueryService
import com.dawidpawliczek.app.marketData.service.OrderBookService
import com.dawidpawliczek.app.marketData.structures.OrderBookL2snapshot
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.security.SecurityRequirements
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/marketdata")
@Tag(name = "Market data")
@SecurityRequirements
class OrderBookController(
    private val orderBookService: OrderBookService,
) {
    @GetMapping("/book")
    @Operation(
        summary = "Get the order book",
        description = "Returns every price level of both sides, best first, with the sequence number of the last event applied.",
    )
    @ApiResponse(responseCode = "200", description = "Current order book")
    fun book(): OrderBookL2snapshot = orderBookService.orderBookL2snapshot()
}
