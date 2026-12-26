package com.dawidpawliczek.engine.domain;

import com.dawidpawliczek.contracts.SelfTradePrevention;
import com.dawidpawliczek.contracts.Side;
import com.dawidpawliczek.engine.fact.Cancelled;
import com.dawidpawliczek.engine.fact.Expired;
import com.dawidpawliczek.engine.fact.Fact;
import com.dawidpawliczek.engine.fact.Matched;
import com.dawidpawliczek.engine.fact.Rested;
import java.util.*;

public final class OrderBook {

    private final NavigableMap<Long, Deque<Order>> bids = new TreeMap<>(Comparator.reverseOrder());
    private final NavigableMap<Long, Deque<Order>> asks = new TreeMap<>();

    private final Map<OpenKey, Order> open = new HashMap<>();

    private record OpenKey(long userId, long clientOrderId) {}

    public NavigableMap<Long, Deque<Order>> bids() {
        return bids;
    }

    public NavigableMap<Long, Deque<Order>> asks() {
        return asks;
    }

    public boolean isOpen(long userId, long clientOrderId) {
        return open.containsKey(new OpenKey(userId, clientOrderId));
    }

    public Order cancel(long userId, long clientOrderId) {
        Order removed = open.remove(new OpenKey(userId, clientOrderId));
        if (removed == null) return null;
        var side = removed.side() == Side.BUY ? bids : asks;
        var level = side.get(removed.price());
        level.remove(removed);
        if (level.isEmpty()) side.remove(removed.price());
        return removed;
    }

    public long calculateMarketOrderValue(long quantity, long userId, SelfTradePrevention selfTradePrevention) {
        long cost = 0;
        long remaining = quantity;
        for (var level : asks.entrySet()) {
            long price = level.getKey();
            for (Order resting : level.getValue()) {
                if (remaining <= 0) return cost;
                if (resting.userId() == userId) {
                    if (selfTradePrevention == SelfTradePrevention.CANCEL_MAKER) continue;
                    return cost;
                }
                long fill = Math.min(remaining, resting.quantity());
                try {
                    cost = Math.addExact(cost, Math.multiplyExact(fill, price));
                } catch (ArithmeticException e) {
                    return -1;
                }
                remaining -= fill;
            }
        }
        return cost;
    }

    public List<Fact> submit(Order incoming, SelfTradePrevention selfTradePrevention) {

        List<Fact> facts = new ArrayList<>();

        NavigableMap<Long, Deque<Order>> opposite = (incoming.side() == Side.BUY) ? asks : bids;

        while (incoming.quantity() > 0 && !opposite.isEmpty()) {

            var bestQueue = opposite.firstEntry();
            Order maker = bestQueue.getValue().peekFirst();

            if (!isMatch(incoming, maker)) {
                break;
            } else if (maker.userId() == incoming.userId()) {
                if (selfTradePrevention == SelfTradePrevention.CANCEL_MAKER
                        || selfTradePrevention == SelfTradePrevention.CANCEL_BOTH) {
                    cancel(maker.userId(), maker.clientOrderId());
                    facts.add(new Cancelled(
                            maker.id(),
                            maker.userId(),
                            maker.clientOrderId(),
                            maker.side(),
                            maker.price(),
                            maker.quantity()));
                }
                if (selfTradePrevention == SelfTradePrevention.CANCEL_TAKER
                        || selfTradePrevention == SelfTradePrevention.CANCEL_BOTH) {
                    facts.add(expired(incoming));
                    return facts;
                }
            } else {
                long restingPrice = bestQueue.getKey();

                long filled = Math.min(incoming.quantity(), maker.quantity());
                facts.add(new Matched(
                        maker.id(),
                        maker.userId(),
                        maker.clientOrderId(),
                        incoming.id(),
                        incoming.userId(),
                        incoming.clientOrderId(),
                        incoming.side(),
                        restingPrice,
                        filled));

                incoming.reduce(filled);
                maker.reduce(filled);

                if (maker.quantity() == 0) {
                    bestQueue.getValue().pollFirst();
                    open.remove(new OpenKey(maker.userId(), maker.clientOrderId()));
                }
                if (bestQueue.getValue().isEmpty()) opposite.remove(restingPrice);
            }
        }

        if (incoming.quantity() > 0 && !incoming.isMarket()) {
            var ourSide = (incoming.side() == Side.BUY) ? bids : asks;
            ourSide.computeIfAbsent(incoming.price(), _ -> new ArrayDeque<>()).add(incoming);
            open.put(new OpenKey(incoming.userId(), incoming.clientOrderId()), incoming);
            facts.add(new Rested(
                    incoming.id(),
                    incoming.userId(),
                    incoming.clientOrderId(),
                    incoming.side(),
                    incoming.price(),
                    incoming.quantity()));
        } else if (incoming.quantity() > 0) {
            facts.add(expired(incoming));
        }

        return facts;
    }

    private static Expired expired(Order order) {
        return new Expired(order.id(), order.userId(), order.clientOrderId(), order.side(), order.quantity());
    }

    private boolean isMatch(Order incoming, Order best) {
        if (incoming.isMarket()) return true;
        if (incoming.side() == Side.BUY) {
            return incoming.price() >= best.price();
        } else {
            return incoming.price() <= best.price();
        }
    }

    public void restore(List<Order> orders) {
        if (!open.isEmpty()) {
            throw new IllegalStateException("order book is not empty");
        }
        for (Order order : orders) {
            open.put(new OpenKey(order.userId(), order.clientOrderId()), order);
            var side = (order.side() == Side.BUY) ? bids : asks;
            side.computeIfAbsent(order.price(), _ -> new ArrayDeque<>()).add(order);
        }
    }
}
