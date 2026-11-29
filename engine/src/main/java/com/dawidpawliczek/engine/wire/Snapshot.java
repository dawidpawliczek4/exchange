package com.dawidpawliczek.engine.wire;

import com.dawidpawliczek.engine.domain.Order;
import java.util.List;

public record Snapshot(
        byte[] outputState,
        long nextOrderId,
        long sourceWatermark,
        long walPosition,
        List<WalletBalance> wallets,
        List<Order> orders) {

    public record WalletBalance(
            long userId, long availableCash, long availableAsset, long reservedCash, long reservedAsset) {}
}
