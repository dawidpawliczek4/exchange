package com.dawidpawliczek.engine.application;

import com.dawidpawliczek.contracts.Asset;
import com.dawidpawliczek.contracts.Side;
import com.dawidpawliczek.engine.domain.Ledger;
import com.dawidpawliczek.engine.domain.Order;
import com.dawidpawliczek.engine.domain.OrderBook;
import com.dawidpawliczek.engine.domain.TouchedBalances;
import com.dawidpawliczek.engine.fact.Accepted;
import com.dawidpawliczek.engine.fact.BalanceChanged;
import com.dawidpawliczek.engine.fact.CancelFailed;
import com.dawidpawliczek.engine.fact.Cancelled;
import com.dawidpawliczek.engine.fact.DepositFailed;
import com.dawidpawliczek.engine.fact.Deposited;
import com.dawidpawliczek.engine.fact.Expired;
import com.dawidpawliczek.engine.fact.Fact;
import com.dawidpawliczek.engine.fact.Matched;
import com.dawidpawliczek.engine.fact.RejectReason;
import com.dawidpawliczek.engine.fact.Rejected;
import com.dawidpawliczek.engine.wire.CancelRecord;
import com.dawidpawliczek.engine.wire.DepositRecord;
import com.dawidpawliczek.engine.wire.PlaceRecord;
import com.dawidpawliczek.engine.wire.WalRecord;
import java.util.ArrayList;
import java.util.List;

public final class Engine {

    private final OrderBook orderBook = new OrderBook();
    private final Ledger ledger = new Ledger();

    public OrderBook orderBook() {
        return orderBook;
    }

    public Ledger ledger() {
        return ledger;
    }

    public List<Fact> apply(WalRecord record) {
        return switch (record) {
            case PlaceRecord r -> applyPlace(r.order());
            case CancelRecord r -> applyCancel(r.clientOrderId(), r.userId());
            case DepositRecord r -> applyDeposit(r.userId(), r.clientDepositId(), r.asset(), r.quantity());
        };
    }

    private List<Fact> applyPlace(Order order) {
        if (isInvalid(order)) {
            return rejected(order, RejectReason.INVALID_ORDER);
        }
        if (orderBook.isOpen(order.userId(), order.clientOrderId())) {
            return rejected(order, RejectReason.DUPLICATE_CLIENT_ORDER_ID);
        }
        var touched = new TouchedBalances();
        boolean reserved;
        if (order.side() == Side.BUY) {
            long cost = order.isMarket()
                    ? orderBook.calculateMarketOrderValue(order.quantity())
                    : order.price() * order.quantity();
            reserved = cost >= 0 && ledger.reserveCash(order.userId(), cost, touched);
        } else {
            reserved = ledger.reserveAsset(order.userId(), order.quantity(), touched);
        }
        if (!reserved) {
            return rejected(order, RejectReason.NSF);
        }
        List<Fact> facts = new ArrayList<>();
        facts.add(new Accepted(
                order.id(),
                order.userId(),
                order.clientOrderId(),
                order.side(),
                order.price(),
                order.isMarket(),
                order.quantity()));

        for (Fact fact : orderBook.submit(order)) {
            facts.add(fact);
            switch (fact) {
                case Matched match -> {
                    long buyerId = order.side() == Side.BUY ? match.takerUserId() : match.makerUserId();
                    long sellerId = order.side() == Side.BUY ? match.makerUserId() : match.takerUserId();
                    ledger.settle(buyerId, sellerId, match.price(), match.quantity(), touched);
                    if (order.side() == Side.BUY && !order.isMarket() && order.price() > match.price()) {
                        ledger.releaseCash(order.userId(), (order.price() - match.price()) * match.quantity(), touched);
                    }
                }
                case Expired expired
                when expired.side() == Side.SELL ->
                    ledger.releaseAsset(expired.userId(), expired.remainingQuantity(), touched);
                default -> {}
            }
        }
        return withBalances(facts, touched);
    }

    private List<Fact> applyCancel(long clientOrderId, long userId) {
        Order cancelled = orderBook.cancel(userId, clientOrderId);
        if (cancelled == null) {
            return List.of(new CancelFailed(userId, clientOrderId));
        }
        var touched = new TouchedBalances();
        if (cancelled.side() == Side.BUY) {
            ledger.releaseCash(cancelled.userId(), cancelled.price() * cancelled.quantity(), touched);
        } else {
            ledger.releaseAsset(cancelled.userId(), cancelled.quantity(), touched);
        }
        List<Fact> facts = new ArrayList<>();
        facts.add(new Cancelled(
                cancelled.id(),
                cancelled.userId(),
                cancelled.clientOrderId(),
                cancelled.side(),
                cancelled.price(),
                cancelled.quantity()));
        return withBalances(facts, touched);
    }

    private List<Fact> applyDeposit(long userId, long clientDepositId, Asset asset, long quantity) {
        var touched = new TouchedBalances();
        if (!ledger.deposit(userId, asset, quantity, touched)) {
            return List.of(new DepositFailed(userId, clientDepositId, asset, quantity));
        }
        List<Fact> facts = new ArrayList<>();
        facts.add(new Deposited(userId, clientDepositId, asset, quantity));
        return withBalances(facts, touched);
    }

    private List<Fact> withBalances(List<Fact> facts, TouchedBalances touched) {
        for (var t : touched.list()) {
            facts.add(new BalanceChanged(
                    t.userId(),
                    t.asset(),
                    ledger.availableBalanceOf(t.userId(), t.asset()),
                    ledger.reservedBalanceOf(t.userId(), t.asset())));
        }
        return facts;
    }

    private List<Fact> rejected(Order order, RejectReason reason) {
        return List.of(new Rejected(order.userId(), order.clientOrderId(), reason));
    }

    private static boolean isInvalid(Order order) {
        if (order.quantity() <= 0) return true;
        if (order.isMarket()) return false;
        return order.price() <= 0 || limitCost(order.price(), order.quantity()) < 0;
    }

    private static long limitCost(long price, long quantity) {
        try {
            return Math.multiplyExact(price, quantity);
        } catch (ArithmeticException e) {
            return -1;
        }
    }
}
