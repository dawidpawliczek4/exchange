package com.dawidpawliczek.engine.domain;

import com.dawidpawliczek.contracts.Side;

public final class Order {

    private final long id;
    private final long userId;
    private final long clientOrderId;
    private final Side side;
    private final long price;
    private final boolean market;
    private long quantity;

    public Order(long id, long userId, long clientOrderId, Side side, long price, boolean market, long quantity) {
        this.id = id;
        this.userId = userId;
        this.clientOrderId = clientOrderId;
        this.side = side;
        this.price = price;
        this.market = market;
        this.quantity = quantity;
    }

    public long id() {
        return id;
    }

    public long userId() {
        return userId;
    }

    public long clientOrderId() {
        return clientOrderId;
    }

    public Side side() {
        return side;
    }

    public long price() {
        return price;
    }

    public long quantity() {
        return quantity;
    }

    public boolean isMarket() {
        return market;
    }

    public void reduce(long quantity) {
        this.quantity -= quantity;
    }
}
