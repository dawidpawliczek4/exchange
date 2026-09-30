package com.dawidpawliczek.engine.fact;

import com.dawidpawliczek.contracts.Side;

public record Matched(
        long makerOrderId,
        long makerUserId,
        long makerClientOrderId,
        long takerOrderId,
        long takerUserId,
        long takerClientOrderId,
        Side takerSide,
        long price,
        long quantity)
        implements Fact {}
