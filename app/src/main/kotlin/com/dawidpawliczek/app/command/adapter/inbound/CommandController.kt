package com.dawidpawliczek.app.command.adapter.inbound

import com.dawidpawliczek.app.command.adapter.inbound.dto.DepositRequest
import com.dawidpawliczek.app.command.adapter.inbound.dto.DepositResponse
import com.dawidpawliczek.app.command.adapter.inbound.dto.PlaceOrderRequest
import com.dawidpawliczek.app.command.adapter.inbound.dto.PlaceOrderResponse
import com.dawidpawliczek.app.command.application.port.inbound.CommandUseCase
import com.dawidpawliczek.app.command.application.service.ClientIds
import com.dawidpawliczek.contracts.command.CancelOrderCommand
import com.dawidpawliczek.contracts.command.DepositCommand
import com.dawidpawliczek.contracts.command.PlaceOrderCommand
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
    private val commandService: CommandUseCase,
    private val clientIds: ClientIds,
) {
    @PostMapping("/order")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun postOrder(
        @AuthenticationPrincipal userId: Long,
        @RequestBody placeOrderRequest: PlaceOrderRequest,
    ): PlaceOrderResponse {
        val clientOrderId = placeOrderRequest.clientOrderId ?: clientIds.next()
        commandService.placeOrder(
            PlaceOrderCommand(
                userId,
                clientOrderId,
                placeOrderRequest.side,
                placeOrderRequest.price,
                placeOrderRequest.market,
                placeOrderRequest.quantity,
            ),
        )
        return PlaceOrderResponse(clientOrderId)
    }

    @DeleteMapping("/order/{clientOrderId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun cancelOrder(
        @AuthenticationPrincipal userId: Long,
        @PathVariable clientOrderId: Long,
    ) = commandService.cancelOrder(
        CancelOrderCommand(
            userId,
            clientOrderId,
        ),
    )

    @PostMapping("/deposit")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun deposit(
        @AuthenticationPrincipal userId: Long,
        @RequestBody depositRequest: DepositRequest,
    ): DepositResponse {
        val clientDepositId = depositRequest.clientDepositId ?: clientIds.next()
        commandService.deposit(
            DepositCommand(
                userId,
                clientDepositId,
                depositRequest.asset,
                depositRequest.quantity,
            ),
        )
        return DepositResponse(clientDepositId)
    }
}
