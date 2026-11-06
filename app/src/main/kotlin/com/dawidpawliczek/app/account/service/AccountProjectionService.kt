package com.dawidpawliczek.app.account.service

import com.dawidpawliczek.app.account.repository.AccountProjectionRepository
import com.dawidpawliczek.app.account.structures.DepositStatus
import com.dawidpawliczek.app.account.structures.OrderStatus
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
    private val repository: AccountProjectionRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    fun project(events: List<AccountEvent>) {
        events.distinctBy { it.userId() }.forEach { repository.ensureUser(it.userId(), it.timestamp()) }
        events.forEach(::apply)
    }

    private fun apply(event: AccountEvent) {
        when (event) {
            is BalanceChanged -> {
                repository.saveBalance(event)
            }

            is DepositAccepted -> {
                repository.saveDeposit(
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
                repository.saveDeposit(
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
                repository.openOrder(event)
            }

            is OrderRejected -> {
                repository.rejectOrder(event)
            }

            is OrderFilled -> {
                repository.fillOrder(event)
            }

            is OrderCancelled -> {
                repository.closeOrder(event.seq, event.timestamp, event.userId, event.orderId, OrderStatus.CANCELLED)
            }

            is OrderExpired -> {
                repository.closeOrder(event.seq, event.timestamp, event.userId, event.orderId, OrderStatus.EXPIRED)
            }

            is CancelRejected -> {
                log.debug("cancel rejected for user {} client order {}", event.userId, event.clientOrderId)
            }
        }
    }
}
