package com.dawidpawliczek.contracts.event;

public record OrderAccepted(long seq, long timestamp, long userId, long clientOrderId, long orderId)
        implements AccountEvent {}
