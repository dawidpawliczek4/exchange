package com.dawidpawliczek.app.marketData.listener

import com.dawidpawliczek.app.marketData.service.MarketFeedService
import com.dawidpawliczek.contracts.Topics
import com.dawidpawliczek.contracts.event.MarketEventCodec
import org.springframework.kafka.annotation.KafkaListener
import org.springframework.stereotype.Component

@Component
class MarketFeedListener(
    private val marketFeed: MarketFeedService,
) {
    @KafkaListener(topics = [Topics.EVENTS_MARKET], groupId = $$"gateway-feed-${random.uuid}")
    fun onMessage(payload: ByteArray) {
        marketFeed.broadcast(MarketEventCodec.decode(payload))
    }
}
