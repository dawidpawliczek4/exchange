package com.dawidpawliczek.app.account.adapter.inbound.kafka

import com.dawidpawliczek.app.account.application.port.inbound.ProjectAccountEvents
import com.dawidpawliczek.app.config.KafkaListenerConfig
import com.dawidpawliczek.contracts.Topics
import com.dawidpawliczek.contracts.event.AccountEventCodec
import org.springframework.kafka.annotation.KafkaListener
import org.springframework.stereotype.Component

@Component
class KafkaAccountFeedSubscriber(
    private val projectAccountEvents: ProjectAccountEvents,
) {
    @KafkaListener(
        topics = [Topics.EVENTS_ACCOUNT],
        groupId = "gateway-account",
        containerFactory = KafkaListenerConfig.PROJECTION_LISTENER_CONTAINER_FACTORY,
        batch = "true",
        properties = ["auto.offset.reset=earliest"],
    )
    fun onMessages(payloads: List<ByteArray>) {
        projectAccountEvents.project(payloads.map { AccountEventCodec.decode(it) })
    }
}
