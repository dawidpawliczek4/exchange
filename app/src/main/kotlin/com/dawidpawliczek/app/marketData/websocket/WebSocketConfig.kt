package com.dawidpawliczek.app.marketData.websocket

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.socket.config.annotation.EnableWebSocket
import org.springframework.web.socket.config.annotation.WebSocketConfigurer
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry

@Configuration
@EnableWebSocket
class WebSocketConfig : WebSocketConfigurer {
    @Bean(MARKET_EVENT_BROADCASTER)
    fun marketEventBroadcaster() = WebSocketBroadcaster()

    @Bean(ORDER_BOOK_BROADCASTER)
    fun orderBookBroadcaster() = WebSocketBroadcaster()

    override fun registerWebSocketHandlers(registry: WebSocketHandlerRegistry) {
        registry
            .addHandler(marketEventBroadcaster(), MARKET_EVENT_PATH)
            .addHandler(orderBookBroadcaster(), ORDER_BOOK_PATH)
            .setAllowedOrigins("*")
    }

    companion object {
        const val MARKET_EVENT_BROADCASTER = "marketEventBroadcaster"
        const val ORDER_BOOK_BROADCASTER = "orderBookBroadcaster"
        const val MARKET_EVENT_PATH = "/marketdata/events/stream"
        const val ORDER_BOOK_PATH = "/marketdata/book/stream"
    }
}
