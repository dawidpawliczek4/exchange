package com.dawidpawliczek.contracts.event;

public sealed interface MarketEvent permits TradeEvent, OrderAdded, OrderDeleted {
    long seq();

    long timestamp();
}
