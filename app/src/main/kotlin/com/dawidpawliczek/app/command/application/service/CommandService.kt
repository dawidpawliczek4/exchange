package com.dawidpawliczek.app.command.application.service

import com.dawidpawliczek.app.command.application.port.inbound.CommandUseCase
import com.dawidpawliczek.app.command.application.port.outbound.CommandPublisher
import com.dawidpawliczek.contracts.command.CancelOrderCommand
import com.dawidpawliczek.contracts.command.DepositCommand
import com.dawidpawliczek.contracts.command.PlaceOrderCommand
import org.springframework.stereotype.Service

@Service
class CommandService(
    private val publisher: CommandPublisher,
) : CommandUseCase {
    override fun placeOrder(command: PlaceOrderCommand) {
        validate(command)
        publisher.publish(command)
    }

    private fun validate(command: PlaceOrderCommand) {
        if (command.price <= 0 || command.quantity <= 0 || command.clientOrderId <= 0) {
            throw IllegalArgumentException("Invalid request")
        }
    }

    override fun cancelOrder(command: CancelOrderCommand) {
        publisher.publish(command)
    }

    override fun deposit(command: DepositCommand) {
        validate(command)
        publisher.publish(command)
    }

    private fun validate(command: DepositCommand) {
        if (command.quantity <= 0 || command.clientDepositId <= 0) {
            throw IllegalArgumentException("Invalid request")
        }
    }
}
