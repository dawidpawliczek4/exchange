package com.dawidpawliczek.app.marketData.service

import com.dawidpawliczek.contracts.event.MarketEvent
import org.springframework.stereotype.Service
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

@Service
class OrderBookService {
    private var orderBook = OrderBook()
    private val rw = ReentrantReadWriteLock()

    fun apply(event: MarketEvent) =
        rw.write {
            orderBook.apply(event)
        }

    fun orderBookL2snapshot() =
        rw.read {
            orderBook.orderBookL2snapshot()
        }

    fun reset() =
        rw.write {
            orderBook = OrderBook()
        }
}
