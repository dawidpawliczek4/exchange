package com.dawidpawliczek.contracts.event;

public sealed interface AccountEvent
        permits DepositAccepted,
                DepositRejected,
                OrderRejected,
                OrderAccepted,
                CancelRejected,
                OrderFilled,
                OrderCancelled {
    long userId();

    long seq();

    long timestamp();
}
