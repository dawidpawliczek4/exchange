package com.dawidpawliczek.engine.domain;

import com.dawidpawliczek.contracts.Asset;
import java.util.HashMap;

public class Ledger {

    // userId -> Wallet
    HashMap<Long, Wallet> walletHashMap = new HashMap<>();

    public boolean deposit(long userId, Asset asset, long quantity, TouchedBalances touched) {
        if (quantity > 0 && canAdd(quantity, balanceOf(userId, asset))) {
            Wallet wallet = walletHashMap.computeIfAbsent(userId, _ -> new Wallet());
            if (asset == Asset.QUOTE) {
                wallet.cash += quantity;
            } else {
                wallet.asset += quantity;
            }
            touched.add(userId, asset);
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

    public long balanceOf(long userId, Asset asset) {
        return asset == Asset.QUOTE ? cashOf(userId) : assetOf(userId);
    }

    public boolean reserveCash(long userId, long quantity, TouchedBalances touched) {
        if (quantity < 0 || cashOf(userId) < quantity) {
            return false;
        }
        if (quantity > 0) {
            wallet(userId).cash -= quantity;
            touched.add(userId, Asset.QUOTE);
        }
        return true;
    }

    public boolean reserveAsset(long userId, long quantity, TouchedBalances touched) {
        if (quantity < 0 || assetOf(userId) < quantity) {
            return false;
        }
        if (quantity > 0) {
            wallet(userId).asset -= quantity;
            touched.add(userId, Asset.BASE);
        }
        return true;
    }

    public void releaseAsset(long userId, long quantity, TouchedBalances touched) {
        if (quantity == 0) return;
        wallet(userId).asset += quantity;
        touched.add(userId, Asset.BASE);
    }

    public void releaseCash(long userId, long quantity, TouchedBalances touched) {
        if (quantity == 0) return;
        wallet(userId).cash += quantity;
        touched.add(userId, Asset.QUOTE);
    }

    // paying legs were already taken at reserve time, so settle only credits the receiving legs
    public void settle(long buyerId, long sellerId, long price, long quantity, TouchedBalances touched) {
        wallet(buyerId).asset += quantity;
        touched.add(buyerId, Asset.BASE);
        wallet(sellerId).cash += price * quantity;
        touched.add(sellerId, Asset.QUOTE);
    }

    private Wallet wallet(long userId) {
        Wallet wallet = walletHashMap.get(userId);
        if (wallet == null) {
            throw new IllegalStateException("no wallet for user " + userId);
        }
        return wallet;
    }
}
