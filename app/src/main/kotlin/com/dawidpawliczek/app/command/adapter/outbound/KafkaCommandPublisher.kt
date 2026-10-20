package com.dawidpawliczek.app.command.adapter.outbound

import com.dawidpawliczek.app.command.application.port.outbound.CommandPublisher
import com.dawidpawliczek.contracts.Topics
import com.dawidpawliczek.contracts.command.Command
import com.dawidpawliczek.contracts.command.CommandCodec
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.stereotype.Component

@Component
class KafkaCommandPublisher(
    private val kafka: KafkaTemplate<String, ByteArray>,
) : CommandPublisher {
    override fun publish(command: Command) {
        kafka.send(Topics.COMMANDS, CommandCodec.encode(command))
    }
}
