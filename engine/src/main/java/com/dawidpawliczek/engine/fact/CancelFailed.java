package com.dawidpawliczek.engine.fact;

public record CancelFailed(long userId, long clientOrderId) implements Fact {}
