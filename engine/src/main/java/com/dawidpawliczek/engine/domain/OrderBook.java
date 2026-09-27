package com.dawidpawliczek.engine.domain;

import com.dawidpawliczek.contracts.*;
import com.dawidpawliczek.contracts.event.CancelEvent;
import com.dawidpawliczek.contracts.event.MarketEvent;
import com.dawidpawliczek.contracts.event.TradeEvent;
import java.util.*;

public final class OrderBook {

    private final NavigableMap<Long, Deque<Order>> bids = new TreeMap<>(Comparator.reverseOrder());
    private final NavigableMap<Long, Deque<Order>> asks = new TreeMap<>();

    private final Map<OpenKey, Order> open = new HashMap<>();

    private long seq = 0;

    private record OpenKey(long userId, long clientOrderId) {}

    public record CancelResult(CancelEvent event, Order cancelled) {}

    public synchronized boolean isOpen(long userId, long clientOrderId) {
        return open.containsKey(new OpenKey(userId, clientOrderId));
    }

    public synchronized CancelResult cancel(long userId, long clientOrderId, long timestamp) {
        Order removed = open.remove(new OpenKey(userId, clientOrderId));
        if (removed == null) return null;
        var side = removed.side() == Side.BUY ? bids : asks;
        var level = side.get(removed.price());
        level.remove(removed);
        if (level.isEmpty()) side.remove(removed.price());
        return new CancelResult(new CancelEvent(++seq, timestamp, removed.userId(), removed.id()), removed);
    }

    public synchronized long calculateMarketOrderValue(long quantity) {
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

    public synchronized List<MarketEvent> submit(Order incoming, long timestamp) {

        List<MarketEvent> events = new ArrayList<>();

        NavigableMap<Long, Deque<Order>> opposite = (incoming.side() == Side.BUY) ? asks : bids;

        while (incoming.quantity() > 0 && !opposite.isEmpty()) {

            var bestQueue = opposite.firstEntry();
            Order maker = bestQueue.getValue().peekFirst();

            if (isMatch(incoming, maker)) {
                long restingPrice = bestQueue.getKey();

                long filled = Math.min(incoming.quantity(), maker.quantity());
                Trade trade =
                        new Trade(maker.id(), maker.userId(), incoming.id(), incoming.userId(), restingPrice, filled);
                events.add(new TradeEvent(++seq, timestamp, trade));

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

        return events;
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
