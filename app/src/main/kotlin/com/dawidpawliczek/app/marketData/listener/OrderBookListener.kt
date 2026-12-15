package com.dawidpawliczek.app.marketData.listener

import com.dawidpawliczek.app.config.KafkaListenerConfig
import com.dawidpawliczek.app.marketData.service.OrderBookFeedService
import com.dawidpawliczek.app.marketData.service.OrderBookService
import com.dawidpawliczek.contracts.Topics
import com.dawidpawliczek.contracts.event.MarketEventCodec
import org.slf4j.LoggerFactory
import org.springframework.kafka.annotation.KafkaListener
import org.springframework.kafka.annotation.PartitionOffset
import org.springframework.kafka.annotation.TopicPartition
import org.springframework.stereotype.Component

@Component
class OrderBookListener(
    private val orderBook: OrderBookService,
    private val feed: OrderBookFeedService,
) {
    private val log = LoggerFactory.getLogger(javaClass)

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
        try {
            for (payload in payloads) {
                orderBook.apply(MarketEventCodec.decode(payload))
            }
        } catch (e: IllegalStateException) {
            log.error("order book projection stopped and serves its last state: {}", e.message)
            throw e
        } finally {
            feed.broadcast(orderBook.orderBookL2snapshot())
        }
    }
}
