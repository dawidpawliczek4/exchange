package com.dawidpawliczek.app.account.structures

import com.dawidpawliczek.contracts.Asset

data class Balances(
    val seq: Long,
    val balances: Map<Asset, Balance>,
)

data class Balance(
    val available: Long,
    val reserved: Long,
)

data class AssetBalance(
    val asset: Asset,
    val available: Long,
    val reserved: Long,
    val seq: Long,
)
