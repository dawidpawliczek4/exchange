package com.dawidpawliczek.app.command.adapter.inbound.dto

import com.dawidpawliczek.contracts.Asset

data class DepositRequest(
    val asset: Asset,
    val quantity: Long,
    val clientDepositId: Long? = null,
)
