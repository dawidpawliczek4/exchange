package com.dawidpawliczek.engine.wire;

public record CancelRecord(long clientOrderId, long userId, long sourceOffset, long timestamp) implements WalRecord {}
