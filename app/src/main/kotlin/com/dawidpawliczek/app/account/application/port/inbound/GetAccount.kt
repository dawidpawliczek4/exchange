package com.dawidpawliczek.app.account.application.port.inbound

import com.dawidpawliczek.app.account.application.model.AccountOrder
import com.dawidpawliczek.app.account.application.model.Balances
import com.dawidpawliczek.app.account.application.model.Deposit

interface GetAccount {
    fun balances(userId: Long): Balances

    fun orders(
        userId: Long,
        open: Boolean,
        clientOrderId: Long?,
    ): List<AccountOrder>

    fun order(
        userId: Long,
        orderId: Long,
    ): AccountOrder?

    fun deposits(
        userId: Long,
        clientDepositId: Long?,
    ): List<Deposit>
}
