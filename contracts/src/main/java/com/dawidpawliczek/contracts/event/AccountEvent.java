package com.dawidpawliczek.contracts.event;

public sealed interface AccountEvent
        permits DepositAccepted, DepositRejected, OrderRejected, OrderAccepted, CancelRejected {
    long userId();

    long seq();

    long timestamp();
}
