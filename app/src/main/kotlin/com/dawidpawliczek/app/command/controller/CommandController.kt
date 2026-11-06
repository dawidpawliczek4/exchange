package com.dawidpawliczek.app.command.controller

import com.dawidpawliczek.app.command.service.CommandService
import com.dawidpawliczek.app.command.structures.DepositRequest
import com.dawidpawliczek.app.command.structures.DepositResponse
import com.dawidpawliczek.app.command.structures.PlaceOrderRequest
import com.dawidpawliczek.app.command.structures.PlaceOrderResponse
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
class CommandController(
    private val commandService: CommandService,
) {
    @PostMapping("/order")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun postOrder(
        @AuthenticationPrincipal userId: Long,
        @RequestBody placeOrderRequest: PlaceOrderRequest,
    ): PlaceOrderResponse = commandService.placeOrder(userId, placeOrderRequest)

    @DeleteMapping("/order/{clientOrderId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun cancelOrder(
        @AuthenticationPrincipal userId: Long,
        @PathVariable clientOrderId: Long,
    ) = commandService.cancelOrder(userId, clientOrderId)

    @PostMapping("/deposit")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun deposit(
        @AuthenticationPrincipal userId: Long,
        @RequestBody depositRequest: DepositRequest,
    ): DepositResponse = commandService.deposit(userId, depositRequest)
}
