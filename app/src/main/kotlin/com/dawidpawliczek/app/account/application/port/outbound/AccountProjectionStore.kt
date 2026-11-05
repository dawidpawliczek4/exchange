package com.dawidpawliczek.app.account.application.port.outbound

import com.dawidpawliczek.app.account.application.model.DepositStatus
import com.dawidpawliczek.app.account.application.model.OrderStatus
import com.dawidpawliczek.contracts.Asset
import com.dawidpawliczek.contracts.event.BalanceChanged
import com.dawidpawliczek.contracts.event.OrderAccepted
import com.dawidpawliczek.contracts.event.OrderFilled
import com.dawidpawliczek.contracts.event.OrderRejected

interface AccountProjectionStore {
    fun ensureUser(
        userId: Long,
        timestamp: Long,
    )

    fun saveBalance(event: BalanceChanged)

    fun saveDeposit(
        seq: Long,
        timestamp: Long,
        userId: Long,
        clientDepositId: Long,
        asset: Asset,
        quantity: Long,
        status: DepositStatus,
    )

    fun openOrder(event: OrderAccepted)

    fun rejectOrder(event: OrderRejected)

    fun fillOrder(event: OrderFilled)

    fun closeOrder(
        seq: Long,
        timestamp: Long,
        userId: Long,
        orderId: Long,
        status: OrderStatus,
    )
}
