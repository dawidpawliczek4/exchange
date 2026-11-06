package com.dawidpawliczek.app.command.publisher

import com.dawidpawliczek.contracts.Topics
import com.dawidpawliczek.contracts.command.Command
import com.dawidpawliczek.contracts.command.CommandCodec
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.stereotype.Component

@Component
class CommandPublisher(
    private val kafka: KafkaTemplate<String, ByteArray>,
) {
    fun publish(command: Command) {
        kafka.send(Topics.COMMANDS, CommandCodec.encode(command))
    }
}
