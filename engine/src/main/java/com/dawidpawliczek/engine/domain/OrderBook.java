package com.dawidpawliczek.engine.domain;

import com.dawidpawliczek.contracts.Side;
import com.dawidpawliczek.engine.fact.Matched;
import java.util.*;

public final class OrderBook {

    private final NavigableMap<Long, Deque<Order>> bids = new TreeMap<>(Comparator.reverseOrder());
    private final NavigableMap<Long, Deque<Order>> asks = new TreeMap<>();

    private final Map<OpenKey, Order> open = new HashMap<>();

    private record OpenKey(long userId, long clientOrderId) {}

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

    public long calculateMarketOrderValue(long quantity) {
        long cost = 0;
        long remaining = quantity;
        for (var level : asks.entrySet()) {
            long price = level.getKey();
            for (Order resting : level.getValue()) {
                if (remaining <= 0) return cost;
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

    public List<Matched> submit(Order incoming) {

        List<Matched> matches = new ArrayList<>();

        NavigableMap<Long, Deque<Order>> opposite = (incoming.side() == Side.BUY) ? asks : bids;

        while (incoming.quantity() > 0 && !opposite.isEmpty()) {

            var bestQueue = opposite.firstEntry();
            Order maker = bestQueue.getValue().peekFirst();

            if (isMatch(incoming, maker)) {
                long restingPrice = bestQueue.getKey();

                long filled = Math.min(incoming.quantity(), maker.quantity());
                matches.add(new Matched(
                        maker.id(),
                        maker.userId(),
                        incoming.id(),
                        incoming.userId(),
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
            } else {
                break;
            }
        }

        if (incoming.quantity() > 0 && !incoming.isMarket()) {
            var ourSide = (incoming.side() == Side.BUY) ? bids : asks;
            ourSide.computeIfAbsent(incoming.price(), _ -> new ArrayDeque<>()).add(incoming);
            open.put(new OpenKey(incoming.userId(), incoming.clientOrderId()), incoming);
        }

        return matches;
    }

    private boolean isMatch(Order incoming, Order best) {
        if (incoming.isMarket()) return true;
        if (incoming.side() == Side.BUY) {
            return incoming.price() >= best.price();
        } else {
            return incoming.price() <= best.price();
        }
    }
}
