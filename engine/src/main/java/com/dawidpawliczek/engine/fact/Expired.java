package com.dawidpawliczek.engine.fact;

import com.dawidpawliczek.contracts.Side;

public record Expired(long orderId, long userId, long clientOrderId, Side side, long remainingQuantity)
        implements Fact {}
