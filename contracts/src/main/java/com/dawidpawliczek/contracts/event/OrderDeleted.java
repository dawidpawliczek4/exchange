package com.dawidpawliczek.contracts.event;

public record OrderDeleted(long seq, long timestamp, long orderId) implements MarketEvent {}
