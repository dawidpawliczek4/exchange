package com.dawidpawliczek.app.account.application.port.outbound

import com.dawidpawliczek.app.account.application.model.AccountOrder
import com.dawidpawliczek.app.account.application.model.AssetBalance
import com.dawidpawliczek.app.account.application.model.Deposit

interface AccountRepository {
    fun balances(userId: Long): List<AssetBalance>

    fun orders(
        userId: Long,
        open: Boolean,
        clientOrderId: Long?,
        limit: Int,
    ): List<AccountOrder>

    fun order(
        userId: Long,
        orderId: Long,
    ): AccountOrder?

    fun deposits(
        userId: Long,
        clientDepositId: Long?,
        limit: Int,
    ): List<Deposit>
}
