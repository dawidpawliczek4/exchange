package com.dawidpawliczek.engine.wire;

import com.dawidpawliczek.contracts.SelfTradePrevention;
import com.dawidpawliczek.contracts.Side;

public record PlaceRecord(
        long userId,
        long clientOrderId,
        Side side,
        long price,
        boolean market,
        long quantity,
        SelfTradePrevention selfTradePrevention,
        long sourceOffset,
        long timestamp)
        implements WalRecord {}
