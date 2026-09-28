package com.dawidpawliczek.engine.fact;

import com.dawidpawliczek.contracts.Asset;

public record Deposited(long userId, Asset asset, long quantity) implements Fact {}
