package com.dawidpawliczek.engine.fact;

import com.dawidpawliczek.contracts.Asset;

public record Deposited(long userId, long clientDepositId, Asset asset, long quantity) implements Fact {}
