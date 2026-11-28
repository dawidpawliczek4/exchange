package com.dawidpawliczek.app.account.controller

import com.dawidpawliczek.app.account.service.AccountQueryService
import com.dawidpawliczek.app.account.structures.AccountOrder
import com.dawidpawliczek.app.account.structures.Balances
import com.dawidpawliczek.app.account.structures.Deposit
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException

@RestController
@RequestMapping("/account")
@Tag(name = "Account", description = "The caller's balances, orders and deposits as projected from the account stream")
class AccountController(
    private val account: AccountQueryService,
) {
    @GetMapping("/balances")
    @Operation(
        summary = "Get balances",
        description = "Returns the available and reserved amount of every asset. An asset the caller never held is present with zeros.",
    )
    @ApiResponse(responseCode = "200", description = "Balances of the caller")
    fun balances(
        @AuthenticationPrincipal userId: Long,
    ): Balances = account.balances(userId)

    @GetMapping("/orders")
    @Operation(
        summary = "List orders",
        description = "Returns the caller's orders with their fills, newest first, at most 200.",
    )
    @ApiResponse(responseCode = "200", description = "Orders of the caller")
    @ApiResponse(
        responseCode = "400",
        description = "A query parameter has the wrong type",
        content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemDetail::class))],
    )
    fun orders(
        @AuthenticationPrincipal userId: Long,
        @Parameter(description = "When true, only orders still in the book: open or partially filled")
        @RequestParam(defaultValue = "false") open: Boolean,
        @Parameter(description = "Only the order placed with this client order id")
        @RequestParam(required = false) clientOrderId: Long?,
    ): List<AccountOrder> = account.orders(userId, open, clientOrderId)

    @GetMapping("/orders/{orderId}")
    @Operation(
        summary = "Get an order",
        description = "Returns one of the caller's orders with its fills, by the id the engine assigned.",
    )
    @ApiResponse(responseCode = "200", description = "The order")
    @ApiResponse(
        responseCode = "400",
        description = "Order id is not a number",
        content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemDetail::class))],
    )
    @ApiResponse(
        responseCode = "404",
        description = "The caller has no order with this id",
        content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemDetail::class))],
    )
    fun order(
        @AuthenticationPrincipal userId: Long,
        @Parameter(description = "Order id assigned by the engine") @PathVariable orderId: Long,
    ): AccountOrder = account.order(userId, orderId) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found")

    @GetMapping("/deposits")
    @Operation(
        summary = "List deposits",
        description = "Returns the caller's accepted and rejected deposits, newest first, at most 200.",
    )
    @ApiResponse(responseCode = "200", description = "Deposits of the caller")
    @ApiResponse(
        responseCode = "400",
        description = "A query parameter has the wrong type",
        content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemDetail::class))],
    )
    fun deposits(
        @AuthenticationPrincipal userId: Long,
        @Parameter(description = "Only the deposit made with this client deposit id")
        @RequestParam(required = false) clientDepositId: Long?,
    ): List<Deposit> = account.deposits(userId, clientDepositId)
}
