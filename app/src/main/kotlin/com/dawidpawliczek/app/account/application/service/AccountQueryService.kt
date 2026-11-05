package com.dawidpawliczek.app.account.application.service

import com.dawidpawliczek.app.account.application.model.AccountOrder
import com.dawidpawliczek.app.account.application.model.Balance
import com.dawidpawliczek.app.account.application.model.Balances
import com.dawidpawliczek.app.account.application.model.Deposit
import com.dawidpawliczek.app.account.application.port.inbound.GetAccount
import com.dawidpawliczek.app.account.application.port.outbound.AccountRepository
import com.dawidpawliczek.contracts.Asset
import org.springframework.stereotype.Service

@Service
class AccountQueryService(
    private val repository: AccountRepository,
) : GetAccount {
    override fun balances(userId: Long): Balances {
        val stored = repository.balances(userId).associateBy { it.asset }
        return Balances(
            seq = stored.values.maxOfOrNull { it.seq } ?: 0,
            balances =
                Asset.entries.associateWith { asset ->
                    stored[asset]?.let { Balance(it.available, it.reserved) } ?: Balance(0, 0)
                },
        )
    }

    override fun orders(
        userId: Long,
        open: Boolean,
        clientOrderId: Long?,
    ): List<AccountOrder> = repository.orders(userId, open, clientOrderId, LIMIT)

    override fun order(
        userId: Long,
        orderId: Long,
    ): AccountOrder? = repository.order(userId, orderId)

    override fun deposits(
        userId: Long,
        clientDepositId: Long?,
    ): List<Deposit> = repository.deposits(userId, clientDepositId, LIMIT)

    private companion object {
        const val LIMIT = 200
    }
}
