package com.dawidpawliczek.contracts.command;

import com.dawidpawliczek.contracts.SelfTradePrevention;
import com.dawidpawliczek.contracts.Side;

public record PlaceOrderCommand(
        long userId,
        long clientOrderId,
        Side side,
        long price,
        boolean market,
        long quantity,
        SelfTradePrevention selfTradePrevention)
        implements Command {}
