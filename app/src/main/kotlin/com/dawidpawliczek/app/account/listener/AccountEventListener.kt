package com.dawidpawliczek.app.account.listener

import com.dawidpawliczek.app.account.service.AccountProjectionService
import com.dawidpawliczek.app.config.KafkaListenerConfig
import com.dawidpawliczek.contracts.Topics
import com.dawidpawliczek.contracts.event.AccountEventCodec
import org.springframework.kafka.annotation.KafkaListener
import org.springframework.stereotype.Component

@Component
class AccountEventListener(
    private val projection: AccountProjectionService,
) {
    @KafkaListener(
        topics = [Topics.EVENTS_ACCOUNT],
        groupId = "gateway-account",
        containerFactory = KafkaListenerConfig.PROJECTION_LISTENER_CONTAINER_FACTORY,
        batch = "true",
        properties = ["auto.offset.reset=earliest"],
    )
    fun onMessages(payloads: List<ByteArray>) {
        projection.project(payloads.map { AccountEventCodec.decode(it) })
    }
}
