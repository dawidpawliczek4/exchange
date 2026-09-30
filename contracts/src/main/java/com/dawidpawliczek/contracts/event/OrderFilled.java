package com.dawidpawliczek.contracts.event;

import com.dawidpawliczek.contracts.Liquidity;
import com.dawidpawliczek.contracts.Side;

public record OrderFilled(
        long seq,
        long timestamp,
        long userId,
        long clientOrderId,
        long orderId,
        Side side,
        Liquidity liquidity,
        long price,
        long quantity)
        implements AccountEvent {}
