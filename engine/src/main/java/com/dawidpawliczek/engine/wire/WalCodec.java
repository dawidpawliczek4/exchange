package com.dawidpawliczek.engine.wire;

import com.dawidpawliczek.contracts.Asset;
import com.dawidpawliczek.contracts.SelfTradePrevention;
import com.dawidpawliczek.contracts.Side;
import java.nio.ByteBuffer;

public final class WalCodec {

    private WalCodec() {}

    // cancel  (tag 0, 33B): [1B tag][8B sourceOffset][8B timestamp][8B clientOrderId][8B userId]
    // place   (tag 1, 52B): [1B tag][8B sourceOffset][8B timestamp][8B userId][8B clientOrderId][1B side][8B price][1B
    // market][8B quantity][1B stp]
    // deposit (tag 2, 42B): [1B tag][8B sourceOffset][8B timestamp][8B userId][8B clientDepositId][1B asset][8B
    // quantity]
    private static final byte TAG_CANCEL = 0;
    private static final byte TAG_PLACE = 1;
    private static final byte TAG_DEPOSIT = 2;
    private static final int CANCEL_SIZE = 1 + 8 + 8 + 8 + 8;
    private static final int PLACE_SIZE = 1 + 8 + 8 + 8 + 8 + 1 + 8 + 1 + 8 + 1;
    private static final int DEPOSIT_SIZE = 1 + 8 + 8 + 8 + 8 + 1 + 8;

    public static byte[] encode(WalRecord record) {
        return switch (record) {
            case PlaceRecord r ->
                encodePlace(
                        r.userId(),
                        r.clientOrderId(),
                        r.side(),
                        r.price(),
                        r.market(),
                        r.quantity(),
                        r.selfTradePrevention(),
                        r.sourceOffset(),
                        r.timestamp());
            case CancelRecord r -> encodeCancel(r.clientOrderId(), r.userId(), r.sourceOffset(), r.timestamp());
            case DepositRecord r ->
                encodeDeposit(
                        r.userId(), r.clientDepositId(), r.asset(), r.quantity(), r.sourceOffset(), r.timestamp());
        };
    }

    public static byte[] encodePlace(
            long userId,
            long clientOrderId,
            Side side,
            long price,
            boolean market,
            long quantity,
            SelfTradePrevention selfTradePrevention,
            long sourceOffset,
            long timestamp) {
        ByteBuffer b = ByteBuffer.allocate(PLACE_SIZE);
        b.put(TAG_PLACE);
        b.putLong(sourceOffset);
        b.putLong(timestamp);
        b.putLong(userId);
        b.putLong(clientOrderId);
        b.put((byte) (side == Side.SELL ? 0 : 1));
        b.putLong(price);
        b.put((byte) (market ? 1 : 0));
        b.putLong(quantity);
        b.put(selfTradePrevention.code());
        return b.array();
    }

    public static byte[] encodeDeposit(
            long userId, long clientDepositId, Asset asset, long quantity, long sourceOffset, long timestamp) {
        ByteBuffer b = ByteBuffer.allocate(DEPOSIT_SIZE);
        b.put(TAG_DEPOSIT);
        b.putLong(sourceOffset);
        b.putLong(timestamp);
        b.putLong(userId);
        b.putLong(clientDepositId);
        b.put((byte) (asset == Asset.QUOTE ? 0 : 1));
        b.putLong(quantity);
        return b.array();
    }

    public static byte[] encodeCancel(long clientOrderId, long userId, long sourceOffset, long timestamp) {
        ByteBuffer b = ByteBuffer.allocate(CANCEL_SIZE);
        b.put(TAG_CANCEL);
        b.putLong(sourceOffset);
        b.putLong(timestamp);
        b.putLong(clientOrderId);
        b.putLong(userId);
        return b.array();
    }

    public static WalRecord decode(byte[] payload) {
        ByteBuffer b = ByteBuffer.wrap(payload);
        byte tag = b.get();
        if (tag < TAG_CANCEL || tag > TAG_DEPOSIT) {
            throw new IllegalArgumentException("unsupported WAL record kind: " + tag);
        }
        long sourceOffset = b.getLong();
        long timestamp = b.getLong();
        return switch (tag) {
            case TAG_PLACE -> {
                long userId = b.getLong();
                long clientOrderId = b.getLong();
                Side side = b.get() == 0 ? Side.SELL : Side.BUY;
                long price = b.getLong();
                boolean market = b.get() == 1;
                long quantity = b.getLong();
                var selfTradePrevention = SelfTradePrevention.ofCode(b.get());
                yield new PlaceRecord(
                        userId,
                        clientOrderId,
                        side,
                        price,
                        market,
                        quantity,
                        selfTradePrevention,
                        sourceOffset,
                        timestamp);
            }
            case TAG_CANCEL -> {
                long clientOrderId = b.getLong();
                long userId = b.getLong();
                yield new CancelRecord(clientOrderId, userId, sourceOffset, timestamp);
            }
            case TAG_DEPOSIT -> {
                long userId = b.getLong();
                long clientDepositId = b.getLong();
                Asset asset = b.get() == 0 ? Asset.QUOTE : Asset.BASE;
                long quantity = b.getLong();
                yield new DepositRecord(userId, clientDepositId, asset, quantity, sourceOffset, timestamp);
            }
            default -> throw new AssertionError(tag);
        };
    }
}
