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
import com.dawidpawliczek.engine.wire.*;
import java.util.ArrayList;
import java.util.List;

public final class Engine {

    private final OrderBook orderBook = new OrderBook();
    private final Ledger ledger = new Ledger();
    private long nextOrderId = 0;

    public OrderBook orderBook() {
        return orderBook;
    }

    public Ledger ledger() {
        return ledger;
    }

    public long nextOrderId() {
        return nextOrderId;
    }

    public List<Fact> apply(WalRecord record) {
        return switch (record) {
            case PlaceRecord r -> applyPlace(r);
            case CancelRecord r -> applyCancel(r.clientOrderId(), r.userId());
            case DepositRecord r -> applyDeposit(r.userId(), r.clientDepositId(), r.asset(), r.quantity());
        };
    }

    private List<Fact> applyPlace(PlaceRecord place) {
        if (isInvalid(place)) {
            return rejected(place, RejectReason.INVALID_ORDER);
        }
        if (orderBook.isOpen(place.userId(), place.clientOrderId())) {
            return rejected(place, RejectReason.DUPLICATE_CLIENT_ORDER_ID);
        }
        var touched = new TouchedBalances();
        boolean reserved;
        if (place.side() == Side.BUY) {
            long cost = place.market()
                    ? orderBook.calculateMarketOrderValue(place.quantity(), place.userId(), place.selfTradePrevention())
                    : place.price() * place.quantity();
            reserved = cost >= 0 && ledger.reserveCash(place.userId(), cost, touched);
        } else {
            reserved = ledger.reserveAsset(place.userId(), place.quantity(), touched);
        }
        if (!reserved) {
            return rejected(place, RejectReason.NSF);
        }
        var order = new Order(
                nextOrderId++,
                place.userId(),
                place.clientOrderId(),
                place.side(),
                place.price(),
                place.market(),
                place.quantity());
        List<Fact> facts = new ArrayList<>();
        facts.add(new Accepted(
                order.id(),
                order.userId(),
                order.clientOrderId(),
                order.side(),
                order.price(),
                order.isMarket(),
                order.quantity()));

        for (Fact fact : orderBook.submit(order, place.selfTradePrevention())) {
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
                case Cancelled maker ->
                    release(maker.userId(), maker.side(), maker.price(), maker.remainingQuantity(), touched);
                case Expired expired
                when expired.side() == Side.SELL || !order.isMarket() ->
                    release(expired.userId(), expired.side(), order.price(), expired.remainingQuantity(), touched);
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
        release(cancelled.userId(), cancelled.side(), cancelled.price(), cancelled.quantity(), touched);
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

    private void release(long userId, Side side, long price, long quantity, TouchedBalances touched) {
        if (side == Side.BUY) {
            ledger.releaseCash(userId, price * quantity, touched);
        } else {
            ledger.releaseAsset(userId, quantity, touched);
        }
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

    private List<Fact> rejected(PlaceRecord place, RejectReason reason) {
        return List.of(new Rejected(place.userId(), place.clientOrderId(), reason));
    }

    private static boolean isInvalid(PlaceRecord place) {
        if (place.quantity() <= 0) return true;
        if (place.market()) return false;
        return place.price() <= 0 || limitCost(place.price(), place.quantity()) < 0;
    }

    private static long limitCost(long price, long quantity) {
        try {
            return Math.multiplyExact(price, quantity);
        } catch (ArithmeticException e) {
            return -1;
        }
    }

    void restore(long nextOrderId, List<Snapshot.WalletBalance> wallets, List<Order> orders) {
        this.ledger.restore(wallets);
        this.orderBook.restore(orders);
        this.nextOrderId = nextOrderId;
    }
}
