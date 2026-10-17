package com.dawidpawliczek.app.order.adapter.inbound

import com.dawidpawliczek.app.order.adapter.inbound.dto.DepositRequest
import com.dawidpawliczek.app.order.adapter.inbound.dto.DepositResponse
import com.dawidpawliczek.app.order.adapter.inbound.dto.OrderRequest
import com.dawidpawliczek.app.order.adapter.inbound.dto.PlaceOrderResponse
import com.dawidpawliczek.app.order.application.port.inbound.OrderUseCase
import com.dawidpawliczek.app.order.application.service.ClientOrderIds
import com.dawidpawliczek.contracts.command.CancelOrderCommand
import com.dawidpawliczek.contracts.command.DepositCommand
import com.dawidpawliczek.contracts.command.PlaceOrderCommand
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/order")
class OrderController(
    private val orderService: OrderUseCase,
    private val clientOrderIds: ClientOrderIds,
) {
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun postOrder(
        @AuthenticationPrincipal userId: Long,
        @RequestBody orderRequest: OrderRequest,
    ): PlaceOrderResponse {
        val clientOrderId = orderRequest.clientOrderId ?: clientOrderIds.next()
        orderService.placeOrder(
            PlaceOrderCommand(
                userId,
                clientOrderId,
                orderRequest.side,
                orderRequest.price,
                orderRequest.market,
                orderRequest.quantity,
            ),
        )
        return PlaceOrderResponse(clientOrderId)
    }

    @DeleteMapping("/{clientOrderId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun cancelOrder(
        @AuthenticationPrincipal userId: Long,
        @PathVariable clientOrderId: Long,
    ) = orderService.cancelOrder(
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
        val clientDepositId = depositRequest.clientDepositId ?: clientOrderIds.next()
        orderService.deposit(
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
