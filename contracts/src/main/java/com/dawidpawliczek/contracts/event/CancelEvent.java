package com.dawidpawliczek.contracts.event;

public record CancelEvent(long seq, long timestamp, long userId, long orderId) implements MarketEvent {}
