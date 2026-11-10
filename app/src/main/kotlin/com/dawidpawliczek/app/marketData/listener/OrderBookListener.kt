package com.dawidpawliczek.app.marketData.listener

import com.dawidpawliczek.app.config.KafkaListenerConfig
import com.dawidpawliczek.app.marketData.service.OrderBookService
import com.dawidpawliczek.contracts.Topics
import com.dawidpawliczek.contracts.event.MarketEventCodec
import org.springframework.kafka.annotation.KafkaListener
import org.springframework.kafka.annotation.PartitionOffset
import org.springframework.kafka.annotation.TopicPartition
import org.springframework.stereotype.Component

@Component
class OrderBookListener(
    private val orderBook: OrderBookService,
) {
    @KafkaListener(
        topicPartitions = [
            TopicPartition(
                topic = Topics.EVENTS_MARKET,
                partitions = ["0"],
                partitionOffsets = [PartitionOffset(partition = "*", initialOffset = "0")],
            ),
        ],
        containerFactory = KafkaListenerConfig.PROJECTION_LISTENER_CONTAINER_FACTORY,
        batch = "true",
    )
    fun onMessages(payloads: List<ByteArray>) {
        for (payload in payloads) {
            val event = MarketEventCodec.decode(payload)
            orderBook.apply(event)
        }
    }
}
