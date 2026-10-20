package com.dawidpawliczek.app.command.application.port.outbound

import com.dawidpawliczek.contracts.command.Command

interface CommandPublisher {
    fun publish(command: Command)
}
