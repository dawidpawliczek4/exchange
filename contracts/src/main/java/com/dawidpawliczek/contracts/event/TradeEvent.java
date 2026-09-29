package com.dawidpawliczek.contracts.event;

import com.dawidpawliczek.contracts.Side;

public record TradeEvent(
        long seq, long timestamp, long makerOrderId, long takerOrderId, Side takerSide, long price, long quantity)
        implements MarketEvent {}
