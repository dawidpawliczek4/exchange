package com.dawidpawliczek.app.account.application.port.inbound

import com.dawidpawliczek.contracts.event.AccountEvent

interface ProjectAccountEvents {
    fun project(events: List<AccountEvent>)
}
