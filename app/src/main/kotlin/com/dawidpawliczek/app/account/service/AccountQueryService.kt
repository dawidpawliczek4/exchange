package com.dawidpawliczek.app.account.service

import com.dawidpawliczek.app.account.repository.AccountQueryRepository
import com.dawidpawliczek.app.account.structures.AccountOrder
import com.dawidpawliczek.app.account.structures.Balance
import com.dawidpawliczek.app.account.structures.Balances
import com.dawidpawliczek.app.account.structures.Deposit
import com.dawidpawliczek.contracts.Asset
import org.springframework.stereotype.Service

@Service
class AccountQueryService(
    private val repository: AccountQueryRepository,
) {
    fun balances(userId: Long): Balances {
        val stored = repository.balances(userId).associateBy { it.asset }
        return Balances(
            seq = stored.values.maxOfOrNull { it.seq } ?: 0,
            balances =
                Asset.entries.associateWith { asset ->
                    stored[asset]?.let { Balance(it.available, it.reserved) } ?: Balance(0, 0)
                },
        )
    }

    fun orders(
        userId: Long,
        open: Boolean,
        clientOrderId: Long?,
    ): List<AccountOrder> = repository.orders(userId, open, clientOrderId, LIMIT)

    fun order(
        userId: Long,
        orderId: Long,
    ): AccountOrder? = repository.order(userId, orderId)

    fun deposits(
        userId: Long,
        clientDepositId: Long?,
    ): List<Deposit> = repository.deposits(userId, clientDepositId, LIMIT)

    private companion object {
        const val LIMIT = 200
    }
}
