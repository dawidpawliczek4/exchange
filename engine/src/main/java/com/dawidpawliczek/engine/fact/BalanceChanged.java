package com.dawidpawliczek.engine.fact;

import com.dawidpawliczek.contracts.Asset;

public record BalanceChanged(long userId, Asset asset, long balance) implements Fact {}
