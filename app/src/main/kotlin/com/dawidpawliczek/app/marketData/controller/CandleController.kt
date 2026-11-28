package com.dawidpawliczek.app.marketData.controller

import com.dawidpawliczek.app.marketData.service.CandleQueryService
import com.dawidpawliczek.app.marketData.structures.Candle
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.security.SecurityRequirements
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/marketdata")
@Tag(name = "Market data", description = "Public candles and order book")
@SecurityRequirements
class CandleController(
    private val candleQuery: CandleQueryService,
) {
    @GetMapping("/candles")
    @Operation(
        summary = "List candles",
        description = "Returns five-second candles whose bucket starts in the range, oldest first. A bucket without trades has no candle.",
    )
    @ApiResponse(responseCode = "200", description = "Candles in the range")
    @ApiResponse(
        responseCode = "400",
        description = "Range is empty, reversed or longer than 24 hours, or a parameter is not a number",
        content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemDetail::class))],
    )
    fun candles(
        @Parameter(description = "Start of the range in epoch milliseconds, inclusive; defaults to one hour before the end")
        @RequestParam(required = false) from: Long?,
        @Parameter(description = "End of the range in epoch milliseconds, exclusive; defaults to now")
        @RequestParam(required = false) to: Long?,
    ): List<Candle> = candleQuery.candles(from, to)
}
