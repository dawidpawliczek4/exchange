package com.dawidpawliczek.engine.domain;

public class Wallet {
    long availableCash;
    long availableAsset;
    long reservedCash;
    long reservedAsset;

    public Wallet() {}

    public Wallet(long availableCash, long availableAsset, long reservedCash, long reservedAsset) {
        this.availableCash = availableCash;
        this.availableAsset = availableAsset;
        this.reservedCash = reservedCash;
        this.reservedAsset = reservedAsset;
    }

    public long availableCash() {
        return availableCash;
    }

    public long availableAsset() {
        return availableAsset;
    }

    public long reservedCash() {
        return reservedCash;
    }

    public long reservedAsset() {
        return reservedAsset;
    }
}
