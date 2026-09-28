package com.dawidpawliczek.engine.domain;

import com.dawidpawliczek.contracts.Asset;
import java.util.HashMap;

public class Ledger {

    // userId -> Wallet
    HashMap<Long, Wallet> walletHashMap = new HashMap<>();

    public boolean deposit(long userId, Asset asset, long quantity) {
        if (quantity > 0 && canAdd(quantity, balanceOf(userId, asset))) {
            Wallet wallet = walletHashMap.computeIfAbsent(userId, _ -> new Wallet());
            if (asset == Asset.QUOTE) {
                wallet.cash += quantity;
            } else {
                wallet.asset += quantity;
            }
            return true;
        } else {
            return false;
        }
    }

    static boolean canAdd(long a, long b) {
        return b <= 0 ? Long.MIN_VALUE - b <= a : Long.MAX_VALUE - b >= a;
    }

    public long cashOf(long userId) {
        Wallet wallet = walletHashMap.get(userId);
        return wallet == null ? 0 : wallet.cash;
    }

    public long assetOf(long userId) {
        Wallet wallet = walletHashMap.get(userId);
        return wallet == null ? 0 : wallet.asset;
    }

    private long balanceOf(long userId, Asset asset) {
        return asset == Asset.QUOTE ? cashOf(userId) : assetOf(userId);
    }

    public boolean reserveCash(long userId, long quantity) {
        var user = walletHashMap.get(userId);

        if (quantity < 0 || user == null || user.cash < quantity) {
            return false;
        }

        user.cash -= quantity;
        return true;
    }

    public boolean reserveAsset(long userId, long quantity) {
        var user = walletHashMap.get(userId);

        if (quantity < 0 || user == null || user.asset < quantity) {
            return false;
        }

        user.asset -= quantity;
        return true;
    }

    public void releaseAsset(long userId, long quantity) {
        // if we release - we canceled an order. we can be sure that user exists in hashmap, because to cancel an order,
        // it must first be placed, which required reserve.
        walletHashMap.get(userId).asset += quantity;
    }

    public void releaseCash(long userId, long quantity) {
        // if we release - we canceled an order. we can be sure that user exists in hashmap, because to cancel an order,
        // it must first be placed, which required reserve.
        walletHashMap.get(userId).cash += quantity;
    }

    // paying legs were already taken at reserve time, so settle only credits the receiving legs
    public void settle(long buyerId, long sellerId, long price, long quantity) {
        walletHashMap.get(buyerId).asset += quantity;
        walletHashMap.get(sellerId).cash += price * quantity;
    }
}
