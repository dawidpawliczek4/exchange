package com.dawidpawliczek.contracts.event;

public record CancelRejected(long seq, long timestamp, long userId, long clientOrderId) implements AccountEvent {}
