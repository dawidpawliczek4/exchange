package com.dawidpawliczek.engine.fact;

import com.dawidpawliczek.contracts.Side;

public record Matched(
        long makerOrderId,
        long makerUserId,
        long takerOrderId,
        long takerUserId,
        Side takerSide,
        long price,
        long quantity)
        implements Fact {}
