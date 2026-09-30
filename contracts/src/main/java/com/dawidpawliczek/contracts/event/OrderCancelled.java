package com.dawidpawliczek.contracts.event;

public record OrderCancelled(
        long seq, long timestamp, long userId, long clientOrderId, long orderId, long cancelledQuantity)
        implements AccountEvent {}
