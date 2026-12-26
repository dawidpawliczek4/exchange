package com.dawidpawliczek.contracts;

public enum SelfTradePrevention {
    CANCEL_MAKER,
    CANCEL_TAKER,
    CANCEL_BOTH;

    public byte code() {
        return (byte) ordinal();
    }

    public static SelfTradePrevention ofCode(byte code) {
        return switch (code) {
            case 0 -> CANCEL_MAKER;
            case 1 -> CANCEL_TAKER;
            case 2 -> CANCEL_BOTH;
            default -> throw new IllegalArgumentException("unknown self-trade prevention: " + code);
        };
    }
}
