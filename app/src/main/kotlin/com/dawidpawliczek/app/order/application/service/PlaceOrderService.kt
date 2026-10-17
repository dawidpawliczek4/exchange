package com.dawidpawliczek.app.order.application.service

import com.dawidpawliczek.app.order.application.port.inbound.OrderUseCase
import com.dawidpawliczek.app.order.application.port.outbound.OrderCommandPublisher
import com.dawidpawliczek.contracts.command.CancelOrderCommand
import com.dawidpawliczek.contracts.command.DepositCommand
import com.dawidpawliczek.contracts.command.PlaceOrderCommand
import org.springframework.stereotype.Service

@Service
class PlaceOrderService(
    private val publisher: OrderCommandPublisher,
) : OrderUseCase {
    override fun placeOrder(command: PlaceOrderCommand) {
        validate(command)
        publisher.publish(command)
    }

    private fun validate(orderRequest: PlaceOrderCommand) {
        if (orderRequest.price <= 0 || orderRequest.quantity <= 0 || orderRequest.clientOrderId <= 0) {
            throw IllegalArgumentException("Invalid request")
        }
    }

    override fun cancelOrder(command: CancelOrderCommand) {
        publisher.publish(command)
    }

    override fun deposit(command: DepositCommand) {
        if (command.quantity <= 0 || command.clientDepositId <= 0) {
            throw IllegalArgumentException("Invalid request")
        }
        publisher.publish(command)
    }
}
