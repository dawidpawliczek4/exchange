package com.dawidpawliczek.contracts.event;

public record OrderExpired(
        long seq, long timestamp, long userId, long clientOrderId, long orderId, long expiredQuantity)
        implements AccountEvent {}
