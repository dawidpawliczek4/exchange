package com.dawidpawliczek.contracts.command;

public sealed interface Command permits CancelOrderCommand, DepositCommand, PlaceOrderCommand {}
