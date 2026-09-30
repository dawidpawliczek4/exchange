package com.dawidpawliczek.contracts.event;

public sealed interface AccountEvent
        permits DepositAccepted,
                DepositRejected,
                OrderRejected,
                OrderAccepted,
                CancelRejected,
                OrderFilled,
                OrderCancelled,
                OrderExpired,
                BalanceChanged {
    long userId();

    long seq();

    long timestamp();
}
