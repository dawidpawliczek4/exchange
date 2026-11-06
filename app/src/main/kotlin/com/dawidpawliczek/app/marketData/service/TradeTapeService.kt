package com.dawidpawliczek.app.marketData.service

import com.dawidpawliczek.app.marketData.repository.TradeTapeRepository
import com.dawidpawliczek.contracts.event.MarketEvent
import com.dawidpawliczek.contracts.event.TradeEvent
import org.springframework.stereotype.Service

@Service
class TradeTapeService(
    private val repository: TradeTapeRepository,
) {
    fun record(events: List<MarketEvent>) {
        val trades = events.filterIsInstance<TradeEvent>()
        if (trades.isNotEmpty()) repository.append(trades)
    }
}
