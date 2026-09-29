package com.dawidpawliczek.engine.fact;

import com.dawidpawliczek.contracts.Side;

public record Rested(long orderId, long userId, long clientOrderId, Side side, long price, long remainingQuantity)
        implements Fact {}
