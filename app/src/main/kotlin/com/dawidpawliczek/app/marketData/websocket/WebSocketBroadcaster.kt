package com.dawidpawliczek.app.marketData.websocket

import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketSession
import org.springframework.web.socket.handler.TextWebSocketHandler
import java.util.concurrent.CopyOnWriteArraySet

class WebSocketBroadcaster : TextWebSocketHandler() {
    private val sessions = CopyOnWriteArraySet<WebSocketSession>()

    override fun afterConnectionEstablished(session: WebSocketSession) {
        sessions.add(session)
    }

    override fun afterConnectionClosed(
        session: WebSocketSession,
        status: CloseStatus,
    ) {
        sessions.remove(session)
    }

    fun subscriberCount(): Int = sessions.size

    fun broadcast(json: String) {
        val msg = TextMessage(json)
        for (s in sessions) {
            if (s.isOpen) s.sendMessage(msg)
        }
    }
}
