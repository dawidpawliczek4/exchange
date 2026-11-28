package com.dawidpawliczek.app.account.structures

import com.dawidpawliczek.contracts.Asset
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "A deposit of the caller and its outcome")
data class Deposit(
    @field:Schema(description = "Account stream sequence number of the deposit's outcome")
    val seq: Long,
    val clientDepositId: Long,
    val asset: Asset,
    @field:Schema(description = "Amount in units of the asset")
    val quantity: Long,
    val status: DepositStatus,
    @field:Schema(description = "When the engine processed the deposit, in epoch milliseconds")
    val timestamp: Long,
)

enum class DepositStatus {
    ACCEPTED,
    REJECTED,
}
