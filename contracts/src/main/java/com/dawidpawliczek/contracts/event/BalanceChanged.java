package com.dawidpawliczek.contracts.event;

import com.dawidpawliczek.contracts.Asset;

public record BalanceChanged(long seq, long timestamp, long userId, Asset asset, long available, long reserved)
        implements AccountEvent {}
