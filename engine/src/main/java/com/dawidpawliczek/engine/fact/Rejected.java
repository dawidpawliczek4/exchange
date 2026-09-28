package com.dawidpawliczek.engine.fact;

public record Rejected(long userId, long clientOrderId, RejectReason reason) implements Fact {}
