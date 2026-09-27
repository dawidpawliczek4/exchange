package com.dawidpawliczek.app.order.application.service

import org.springframework.stereotype.Component
import java.util.concurrent.ThreadLocalRandom

@Component
class ClientOrderIds {
    // below 2^53 so the id survives a round trip through a JavaScript number
    fun next(): Long = ThreadLocalRandom.current().nextLong(1, MAX_EXCLUSIVE)

    companion object {
        const val MAX_EXCLUSIVE = 1L shl 53
    }
}
