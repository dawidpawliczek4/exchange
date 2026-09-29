package com.dawidpawliczek.contracts.event;

import com.dawidpawliczek.contracts.Side;

public record OrderAdded(long seq, long timestamp, long orderId, Side side, long price, long quantity)
        implements MarketEvent {}
