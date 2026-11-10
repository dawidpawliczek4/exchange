package com.dawidpawliczek.app.marketData.service

import com.dawidpawliczek.app.marketData.structures.OrderBookL2snapshot
import com.dawidpawliczek.app.marketData.websocket.WebSocketBroadcaster
import com.dawidpawliczek.app.marketData.websocket.WebSocketConfig
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import tools.jackson.databind.ObjectMapper

@Service
class OrderBookFeedService(
    @param:Qualifier(WebSocketConfig.ORDER_BOOK_BROADCASTER)
    private val broadcaster: WebSocketBroadcaster,
    private val mapper: ObjectMapper,
) {
    fun broadcast(book: OrderBookL2snapshot) {
        broadcaster.broadcast(mapper.writeValueAsString(book))
    }
}
