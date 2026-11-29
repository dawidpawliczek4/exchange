package com.dawidpawliczek.engine.wire;

import com.dawidpawliczek.contracts.Side;
import com.dawidpawliczek.engine.domain.Order;
import com.dawidpawliczek.engine.domain.Wallet;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.zip.CRC32;

public final class SnapshotCodec {

    private SnapshotCodec() {}

    private static final byte VERSION = 1;
    private static final int WALLET_SIZE = 8 + 8 + 8 + 8 + 8;
    private static final int ORDER_SIZE = 8 + 8 + 8 + 1 + 8 + 8;
    private static final int CRC_SIZE = 4;
    private static final int FIXED_SIZE = 1 + 4 + 8 + 8 + 8 + 8 + 8 + CRC_SIZE;

    public static byte[] encode(
            byte[] outputState,
            long nextOrderId,
            long sourceWatermark,
            long walPosition,
            Map<Long, Wallet> wallets,
            NavigableMap<Long, Deque<Order>> bids,
            NavigableMap<Long, Deque<Order>> asks) {
        long orderCount = count(bids) + count(asks);
        long size = FIXED_SIZE + outputState.length + (long) wallets.size() * WALLET_SIZE + orderCount * ORDER_SIZE;
        ByteBuffer b = ByteBuffer.allocate(Math.toIntExact(size));

        b.put(VERSION);
        b.putInt(outputState.length);
        b.put(outputState);
        b.putLong(nextOrderId);
        b.putLong(sourceWatermark);

        long[] userIds = new long[wallets.size()];
        int i = 0;
        for (long userId : wallets.keySet()) userIds[i++] = userId;
        Arrays.sort(userIds);
        b.putLong(userIds.length);
        for (long userId : userIds) {
            Wallet w = wallets.get(userId);
            b.putLong(userId);
            b.putLong(w.availableCash());
            b.putLong(w.availableAsset());
            b.putLong(w.reservedCash());
            b.putLong(w.reservedAsset());
        }

        b.putLong(orderCount);
        putSide(b, bids);
        putSide(b, asks);

        b.putLong(walPosition);
        b.putInt(crc(b.array(), b.position()));
        return b.array();
    }

    public static Snapshot decode(byte[] bytes) {
        if (bytes.length < FIXED_SIZE) {
            throw new IllegalArgumentException("snapshot too short: " + bytes.length);
        }
        int body = bytes.length - CRC_SIZE;
        ByteBuffer b = ByteBuffer.wrap(bytes);
        if (b.getInt(body) != crc(bytes, body)) {
            throw new IllegalArgumentException("snapshot checksum mismatch");
        }
        byte version = b.get();
        if (version != VERSION) {
            throw new IllegalArgumentException("unsupported snapshot version: " + version);
        }

        byte[] outputState = new byte[b.getInt()];
        b.get(outputState);
        long nextOrderId = b.getLong();
        long sourceWatermark = b.getLong();

        int walletCount = Math.toIntExact(b.getLong());
        List<Snapshot.WalletBalance> wallets = new ArrayList<>(walletCount);
        for (int i = 0; i < walletCount; i++) {
            wallets.add(new Snapshot.WalletBalance(b.getLong(), b.getLong(), b.getLong(), b.getLong(), b.getLong()));
        }

        int orderCount = Math.toIntExact(b.getLong());
        List<Order> orders = new ArrayList<>(orderCount);
        for (int i = 0; i < orderCount; i++) {
            long id = b.getLong();
            long userId = b.getLong();
            long clientOrderId = b.getLong();
            Side side = b.get() == 0 ? Side.SELL : Side.BUY;
            long price = b.getLong();
            long quantity = b.getLong();
            orders.add(new Order(id, userId, clientOrderId, side, price, false, quantity));
        }

        long walPosition = b.getLong();
        return new Snapshot(outputState, nextOrderId, sourceWatermark, walPosition, wallets, orders);
    }

    private static long count(NavigableMap<Long, Deque<Order>> side) {
        long count = 0;
        for (Deque<Order> level : side.values()) count += level.size();
        return count;
    }

    private static void putSide(ByteBuffer b, NavigableMap<Long, Deque<Order>> side) {
        for (Deque<Order> level : side.values()) {
            for (Order o : level) {
                b.putLong(o.id());
                b.putLong(o.userId());
                b.putLong(o.clientOrderId());
                b.put((byte) (o.side() == Side.SELL ? 0 : 1));
                b.putLong(o.price());
                b.putLong(o.quantity());
            }
        }
    }

    private static int crc(byte[] bytes, int length) {
        CRC32 crc = new CRC32();
        crc.update(bytes, 0, length);
        return (int) crc.getValue();
    }
}
