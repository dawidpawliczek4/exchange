package com.dawidpawliczek.engine.fact;

public sealed interface Fact
        permits Deposited, DepositFailed, Accepted, Rejected, Matched, Rested, Cancelled, CancelFailed {}
