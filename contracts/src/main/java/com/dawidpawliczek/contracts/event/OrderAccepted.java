package com.dawidpawliczek.contracts.event;

import com.dawidpawliczek.contracts.Side;

public record OrderAccepted(
        long seq,
        long timestamp,
        long userId,
        long clientOrderId,
        long orderId,
        Side side,
        long price,
        boolean market,
        long quantity)
        implements AccountEvent {}
