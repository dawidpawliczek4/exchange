package com.dawidpawliczek.app.account.application.model

import com.dawidpawliczek.contracts.Asset

data class Deposit(
    val seq: Long,
    val clientDepositId: Long,
    val asset: Asset,
    val quantity: Long,
    val status: DepositStatus,
    val timestamp: Long,
)

enum class DepositStatus {
    ACCEPTED,
    REJECTED,
}
