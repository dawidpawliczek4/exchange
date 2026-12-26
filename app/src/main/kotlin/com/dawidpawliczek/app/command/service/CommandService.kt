package com.dawidpawliczek.app.command.service

import com.dawidpawliczek.app.command.publisher.CommandPublisher
import com.dawidpawliczek.app.command.structures.DepositRequest
import com.dawidpawliczek.app.command.structures.DepositResponse
import com.dawidpawliczek.app.command.structures.PlaceOrderRequest
import com.dawidpawliczek.app.command.structures.PlaceOrderResponse
import com.dawidpawliczek.contracts.command.CancelOrderCommand
import com.dawidpawliczek.contracts.command.DepositCommand
import com.dawidpawliczek.contracts.command.PlaceOrderCommand
import org.springframework.stereotype.Service

@Service
class CommandService(
    private val publisher: CommandPublisher,
    private val clientIds: ClientIds,
) {
    fun placeOrder(
        userId: Long,
        request: PlaceOrderRequest,
    ): PlaceOrderResponse {
        val clientOrderId = request.clientOrderId ?: clientIds.next()
        val pricedOrMarket = if (request.market) request.price >= 0 else request.price > 0
        if (!pricedOrMarket || request.quantity <= 0 || clientOrderId <= 0) {
            throw IllegalArgumentException("Invalid request")
        }
        publisher.publish(
            PlaceOrderCommand(
                userId,
                clientOrderId,
                request.side,
                request.price,
                request.market,
                request.quantity,
                request.selfTradePrevention,
            ),
        )
        return PlaceOrderResponse(clientOrderId)
    }

    fun cancelOrder(
        userId: Long,
        clientOrderId: Long,
    ) {
        publisher.publish(CancelOrderCommand(userId, clientOrderId))
    }

    fun deposit(
        userId: Long,
        request: DepositRequest,
    ): DepositResponse {
        val clientDepositId = request.clientDepositId ?: clientIds.next()
        if (request.quantity !in 1..MAX_DEPOSIT) {
            throw IllegalArgumentException("Deposit quantity must be between 1 and $MAX_DEPOSIT")
        }
        if (clientDepositId <= 0) {
            throw IllegalArgumentException("Invalid request")
        }
        publisher.publish(DepositCommand(userId, clientDepositId, request.asset, request.quantity))
        return DepositResponse(clientDepositId)
    }

    companion object {
        const val MAX_DEPOSIT = 1_000_000_000L
    }
}
