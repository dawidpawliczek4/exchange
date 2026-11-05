package com.dawidpawliczek.app.account.adapter.inbound.rest

import com.dawidpawliczek.app.account.application.model.AccountOrder
import com.dawidpawliczek.app.account.application.model.Balances
import com.dawidpawliczek.app.account.application.model.Deposit
import com.dawidpawliczek.app.account.application.port.inbound.GetAccount
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException

@RestController
@RequestMapping("/account")
class AccountController(
    private val getAccount: GetAccount,
) {
    @GetMapping("/balances")
    fun balances(
        @AuthenticationPrincipal userId: Long,
    ): Balances = getAccount.balances(userId)

    @GetMapping("/orders")
    fun orders(
        @AuthenticationPrincipal userId: Long,
        @RequestParam(defaultValue = "false") open: Boolean,
        @RequestParam(required = false) clientOrderId: Long?,
    ): List<AccountOrder> = getAccount.orders(userId, open, clientOrderId)

    @GetMapping("/orders/{orderId}")
    fun order(
        @AuthenticationPrincipal userId: Long,
        @PathVariable orderId: Long,
    ): AccountOrder = getAccount.order(userId, orderId) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found")

    @GetMapping("/deposits")
    fun deposits(
        @AuthenticationPrincipal userId: Long,
        @RequestParam(required = false) clientDepositId: Long?,
    ): List<Deposit> = getAccount.deposits(userId, clientDepositId)
}
