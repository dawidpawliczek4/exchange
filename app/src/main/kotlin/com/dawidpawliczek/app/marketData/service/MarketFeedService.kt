package com.dawidpawliczek.app.marketData.service

import com.dawidpawliczek.app.marketData.structures.MarketFrame
import com.dawidpawliczek.app.marketData.websocket.WebSocketBroadcaster
import com.dawidpawliczek.app.marketData.websocket.WebSocketConfig
import com.dawidpawliczek.contracts.event.MarketEvent
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import tools.jackson.databind.ObjectMapper

@Service
class MarketFeedService(
    @param:Qualifier(WebSocketConfig.MARKET_EVENT_BROADCASTER)
    private val broadcaster: WebSocketBroadcaster,
    private val mapper: ObjectMapper,
) {
    fun broadcast(event: MarketEvent) {
        broadcaster.broadcast(mapper.writeValueAsString(MarketFrame.of(event)))
    }
}
