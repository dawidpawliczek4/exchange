package com.dawidpawliczek.engine.fact;

import com.dawidpawliczek.contracts.Side;

public record Accepted(
        long orderId, long userId, long clientOrderId, Side side, long price, boolean market, long quantity)
        implements Fact {}
