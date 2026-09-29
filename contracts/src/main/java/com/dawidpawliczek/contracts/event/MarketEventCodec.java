package com.dawidpawliczek.contracts.event;

import com.dawidpawliczek.contracts.Side;
import java.nio.ByteBuffer;

public final class MarketEventCodec {

    private MarketEventCodec() {}

    // seq(8) + timestamp(8) + type(1), followed by the type-specific body
    // trade   (type 0, 50B): [header][8B makerOrderId][8B takerOrderId][1B takerSide][8B price][8B qty]
    // deleted (type 1, 25B): [header][8B orderId]
    // added   (type 2, 42B): [header][8B orderId][1B side][8B price][8B qty]
    private static final int HEADER_SIZE = 8 + 8 + 1;
    private static final int TRADE_BODY_SIZE = 8 + 8 + 1 + 8 + 8;
    private static final int DELETED_BODY_SIZE = 8;
    private static final int ADDED_BODY_SIZE = 8 + 1 + 8 + 8;
    private static final byte TYPE_TRADE = 0;
    private static final byte TYPE_DELETED = 1;
    private static final byte TYPE_ADDED = 2;

    public static byte[] encode(MarketEvent event) {
        return switch (event) {
            case TradeEvent e -> {
                ByteBuffer b = header(e, TYPE_TRADE, TRADE_BODY_SIZE);
                b.putLong(e.makerOrderId());
                b.putLong(e.takerOrderId());
                b.put(side(e.takerSide()));
                b.putLong(e.price());
                b.putLong(e.quantity());
                yield b.array();
            }
            case OrderDeleted e -> {
                ByteBuffer b = header(e, TYPE_DELETED, DELETED_BODY_SIZE);
                b.putLong(e.orderId());
                yield b.array();
            }
            case OrderAdded e -> {
                ByteBuffer b = header(e, TYPE_ADDED, ADDED_BODY_SIZE);
                b.putLong(e.orderId());
                b.put(side(e.side()));
                b.putLong(e.price());
                b.putLong(e.quantity());
                yield b.array();
            }
        };
    }

    public static MarketEvent decode(byte[] payload) {
        ByteBuffer b = ByteBuffer.wrap(payload);
        long seq = b.getLong();
        long timestamp = b.getLong();
        byte type = b.get();
        return switch (type) {
            case TYPE_TRADE ->
                new TradeEvent(seq, timestamp, b.getLong(), b.getLong(), side(b.get()), b.getLong(), b.getLong());
            case TYPE_DELETED -> new OrderDeleted(seq, timestamp, b.getLong());
            case TYPE_ADDED -> new OrderAdded(seq, timestamp, b.getLong(), side(b.get()), b.getLong(), b.getLong());
            default -> throw new IllegalArgumentException("Unknown market event type: " + type);
        };
    }

    private static ByteBuffer header(MarketEvent event, byte type, int bodySize) {
        ByteBuffer b = ByteBuffer.allocate(HEADER_SIZE + bodySize);
        b.putLong(event.seq());
        b.putLong(event.timestamp());
        b.put(type);
        return b;
    }

    private static byte side(Side side) {
        return (byte) (side == Side.SELL ? 0 : 1);
    }

    private static Side side(byte b) {
        return b == 0 ? Side.SELL : Side.BUY;
    }
}
