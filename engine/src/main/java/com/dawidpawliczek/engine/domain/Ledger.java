package com.dawidpawliczek.engine.domain;

import com.dawidpawliczek.contracts.Asset;
import com.dawidpawliczek.engine.wire.Snapshot;
import java.util.HashMap;
import java.util.List;

public class Ledger {

    // userId -> Wallet
    HashMap<Long, Wallet> walletHashMap = new HashMap<>();

    public HashMap<Long, Wallet> wallets() {
        return walletHashMap;
    }

    public boolean deposit(long userId, Asset asset, long quantity, TouchedBalances touched) {
        if (quantity > 0 && canAdd(quantity, availableBalanceOf(userId, asset))) {
            Wallet wallet = walletHashMap.computeIfAbsent(userId, _ -> new Wallet());
            if (asset == Asset.QUOTE) {
                wallet.availableCash += quantity;
            } else {
                wallet.availableAsset += quantity;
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

    public long availableCashOf(long userId) {
        Wallet wallet = walletHashMap.get(userId);
        return wallet == null ? 0 : wallet.availableCash;
    }

    public long availableAssetOf(long userId) {
        Wallet wallet = walletHashMap.get(userId);
        return wallet == null ? 0 : wallet.availableAsset;
    }

    public long availableBalanceOf(long userId, Asset asset) {
        return asset == Asset.QUOTE ? availableCashOf(userId) : availableAssetOf(userId);
    }

    public long reservedCashOf(long userId) {
        Wallet wallet = walletHashMap.get(userId);
        return wallet == null ? 0 : wallet.reservedCash;
    }

    public long reservedAssetOf(long userId) {
        Wallet wallet = walletHashMap.get(userId);
        return wallet == null ? 0 : wallet.reservedAsset;
    }

    public long reservedBalanceOf(long userId, Asset asset) {
        return asset == Asset.QUOTE ? reservedCashOf(userId) : reservedAssetOf(userId);
    }

    public boolean reserveCash(long userId, long quantity, TouchedBalances touched) {
        if (quantity < 0 || availableCashOf(userId) < quantity) {
            return false;
        }
        if (quantity > 0) {
            var w = wallet(userId);
            w.availableCash -= quantity;
            w.reservedCash += quantity;
            touched.add(userId, Asset.QUOTE);
        }
        return true;
    }

    public boolean reserveAsset(long userId, long quantity, TouchedBalances touched) {
        if (quantity < 0 || availableAssetOf(userId) < quantity) {
            return false;
        }
        if (quantity > 0) {
            var w = wallet(userId);
            w.availableAsset -= quantity;
            w.reservedAsset += quantity;
            touched.add(userId, Asset.BASE);
        }
        return true;
    }

    public void releaseAsset(long userId, long quantity, TouchedBalances touched) {
        if (quantity == 0) return;
        var w = wallet(userId);
        w.availableAsset += quantity;
        w.reservedAsset -= quantity;
        guard(userId, w);
        touched.add(userId, Asset.BASE);
    }

    public void releaseCash(long userId, long quantity, TouchedBalances touched) {
        if (quantity == 0) return;
        var w = wallet(userId);
        w.availableCash += quantity;
        w.reservedCash -= quantity;
        guard(userId, w);
        touched.add(userId, Asset.QUOTE);
    }

    public void settle(long buyerId, long sellerId, long price, long quantity, TouchedBalances touched) {
        var buyerWallet = wallet(buyerId);
        buyerWallet.availableAsset += quantity;
        buyerWallet.reservedCash -= price * quantity;
        guard(buyerId, buyerWallet);
        touched.add(buyerId, Asset.BASE);
        touched.add(buyerId, Asset.QUOTE);

        var sellerWallet = wallet(sellerId);
        sellerWallet.availableCash += price * quantity;
        sellerWallet.reservedAsset -= quantity;
        guard(sellerId, sellerWallet);
        touched.add(sellerId, Asset.QUOTE);
        touched.add(sellerId, Asset.BASE);
    }

    private static void guard(long userId, Wallet w) {
        if (w.availableCash < 0 || w.availableAsset < 0 || w.reservedCash < 0 || w.reservedAsset < 0) {
            throw new IllegalStateException("negative balance for user " + userId);
        }
    }

    private Wallet wallet(long userId) {
        Wallet wallet = walletHashMap.get(userId);
        if (wallet == null) {
            throw new IllegalStateException("no wallet for user " + userId);
        }
        return wallet;
    }

    public void restore(List<Snapshot.WalletBalance> wallets) {
        if (!walletHashMap.isEmpty()) {
            throw new IllegalStateException("ledger is not empty");
        }
        for (var wallet : wallets) {
            walletHashMap.put(
                    wallet.userId(),
                    new Wallet(
                            wallet.availableCash(),
                            wallet.availableAsset(),
                            wallet.reservedCash(),
                            wallet.reservedAsset()));
        }
    }
}
