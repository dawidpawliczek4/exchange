package com.dawidpawliczek.app.account.structures

import com.dawidpawliczek.contracts.Asset
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "Balances of the caller, one entry per asset")
data class Balances(
    @field:Schema(description = "Highest account stream sequence number applied to any balance; 0 before the first event")
    val seq: Long,
    @field:Schema(description = "Balance of each asset, keyed by QUOTE and BASE")
    val balances: Map<Asset, Balance>,
)

@Schema(description = "Amounts of one asset")
data class Balance(
    @field:Schema(description = "Amount free to trade")
    val available: Long,
    @field:Schema(description = "Amount held by orders in the book")
    val reserved: Long,
)

data class AssetBalance(
    val asset: Asset,
    val available: Long,
    val reserved: Long,
    val seq: Long,
)
