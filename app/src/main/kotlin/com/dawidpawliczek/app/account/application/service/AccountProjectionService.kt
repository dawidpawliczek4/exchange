package com.dawidpawliczek.app.account.application.service

import com.dawidpawliczek.app.account.application.model.DepositStatus
import com.dawidpawliczek.app.account.application.model.OrderStatus
import com.dawidpawliczek.app.account.application.port.inbound.ProjectAccountEvents
import com.dawidpawliczek.app.account.application.port.outbound.AccountProjectionStore
import com.dawidpawliczek.contracts.event.AccountEvent
import com.dawidpawliczek.contracts.event.BalanceChanged
import com.dawidpawliczek.contracts.event.CancelRejected
import com.dawidpawliczek.contracts.event.DepositAccepted
import com.dawidpawliczek.contracts.event.DepositRejected
import com.dawidpawliczek.contracts.event.OrderAccepted
import com.dawidpawliczek.contracts.event.OrderCancelled
import com.dawidpawliczek.contracts.event.OrderExpired
import com.dawidpawliczek.contracts.event.OrderFilled
import com.dawidpawliczek.contracts.event.OrderRejected
import jakarta.transaction.Transactional
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

@Service
class AccountProjectionService(
    private val store: AccountProjectionStore,
) : ProjectAccountEvents {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    override fun project(events: List<AccountEvent>) {
        events.distinctBy { it.userId() }.forEach { store.ensureUser(it.userId(), it.timestamp()) }
        events.forEach(::apply)
    }

    private fun apply(event: AccountEvent) {
        when (event) {
            is BalanceChanged -> {
                store.saveBalance(event)
            }

            is DepositAccepted -> {
                store.saveDeposit(
                    event.seq,
                    event.timestamp,
                    event.userId,
                    event.clientDepositId,
                    event.asset,
                    event.quantity,
                    DepositStatus.ACCEPTED,
                )
            }

            is DepositRejected -> {
                store.saveDeposit(
                    event.seq,
                    event.timestamp,
                    event.userId,
                    event.clientDepositId,
                    event.asset,
                    event.quantity,
                    DepositStatus.REJECTED,
                )
            }

            is OrderAccepted -> {
                store.openOrder(event)
            }

            is OrderRejected -> {
                store.rejectOrder(event)
            }

            is OrderFilled -> {
                store.fillOrder(event)
            }

            is OrderCancelled -> {
                store.closeOrder(event.seq, event.timestamp, event.userId, event.orderId, OrderStatus.CANCELLED)
            }

            is OrderExpired -> {
                store.closeOrder(event.seq, event.timestamp, event.userId, event.orderId, OrderStatus.EXPIRED)
            }

            is CancelRejected -> {
                log.debug("cancel rejected for user {} client order {}", event.userId, event.clientOrderId)
            }
        }
    }
}
