package com.dawidpawliczek.app.command.controller

import com.dawidpawliczek.app.command.service.CommandService
import com.dawidpawliczek.app.command.structures.DepositRequest
import com.dawidpawliczek.app.command.structures.DepositResponse
import com.dawidpawliczek.app.command.structures.PlaceOrderRequest
import com.dawidpawliczek.app.command.structures.PlaceOrderResponse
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
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@Tag(name = "Commands", description = "Order entry, cancellation and deposits, acknowledged before the engine processes them")
class CommandController(
    private val commandService: CommandService,
) {
    @PostMapping("/order")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(
        summary = "Place an order",
        description =
            "Publishes a limit or market order for the caller. The response confirms the command was sent, " +
                "not that the order was accepted; the outcome appears in the account orders.",
    )
    @ApiResponse(responseCode = "202", description = "Command sent; the client order id identifies the order")
    @ApiResponse(
        responseCode = "400",
        description = "Body unreadable, or price, quantity or client order id out of range",
        content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemDetail::class))],
    )
    fun postOrder(
        @AuthenticationPrincipal userId: Long,
        @RequestBody placeOrderRequest: PlaceOrderRequest,
    ): PlaceOrderResponse = commandService.placeOrder(userId, placeOrderRequest)

    @DeleteMapping("/order/{clientOrderId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(
        summary = "Cancel an order",
        description =
            "Publishes a cancel for one of the caller's orders. A cancel the engine rejects leaves no trace; " +
                "the order's status in the account orders shows whether it was cancelled.",
    )
    @ApiResponse(responseCode = "202", description = "Command sent", content = [Content()])
    @ApiResponse(
        responseCode = "400",
        description = "Client order id is not a number",
        content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemDetail::class))],
    )
    fun cancelOrder(
        @AuthenticationPrincipal userId: Long,
        @Parameter(description = "Client order id returned when the order was placed") @PathVariable clientOrderId: Long,
    ) = commandService.cancelOrder(userId, clientOrderId)

    @PostMapping("/deposit")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(
        summary = "Deposit an asset",
        description =
            "Publishes a deposit to the caller's account. The response confirms the command was sent; " +
                "the outcome appears in the account deposits.",
    )
    @ApiResponse(responseCode = "202", description = "Command sent; the client deposit id identifies the deposit")
    @ApiResponse(
        responseCode = "400",
        description = "Body unreadable, or quantity or client deposit id out of range",
        content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemDetail::class))],
    )
    fun deposit(
        @AuthenticationPrincipal userId: Long,
        @RequestBody depositRequest: DepositRequest,
    ): DepositResponse = commandService.deposit(userId, depositRequest)
}
