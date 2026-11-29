package com.dawidpawliczek.engine.wire;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.dawidpawliczek.contracts.Side;
import com.dawidpawliczek.engine.domain.Order;
import com.dawidpawliczek.engine.domain.Wallet;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;

class SnapshotCodecTest {

    private static final byte[] OUTPUT_STATE = {1, 2, 3, 4, 5};

    @Test
    void roundTrip() {
        byte[] encoded = SnapshotCodec.encode(OUTPUT_STATE, 77, 7_000_000_123L, 4_000, wallets(1, 2), bids(), asks());

        Snapshot snapshot = SnapshotCodec.decode(encoded);

        assertArrayEquals(OUTPUT_STATE, snapshot.outputState());
        assertEquals(77, snapshot.nextOrderId());
        assertEquals(7_000_000_123L, snapshot.sourceWatermark());
        assertEquals(4_000, snapshot.walPosition());
        assertEquals(
                List.of(new Snapshot.WalletBalance(1, 10, 11, 12, 13), new Snapshot.WalletBalance(2, 20, 21, 22, 23)),
                snapshot.wallets());
        assertEquals(
                List.of(5L, 3L, 4L, 6L, 7L),
                snapshot.orders().stream().map(Order::id).toList());
    }

    @Test
    void sizeIsFixedPartPlusOutputStatePlusFortyPerWalletPlusFortyOnePerOrder() {
        byte[] encoded = SnapshotCodec.encode(OUTPUT_STATE, 0, 0, 0, wallets(1, 2), bids(), asks());

        assertEquals(49 + 5 + 2 * 40 + 5 * 41, encoded.length);
    }

    @Test
    void walletInsertionOrderDoesNotChangeTheBytes() {
        byte[] ascending = SnapshotCodec.encode(OUTPUT_STATE, 1, 2, 3, wallets(1, 2, 3), bids(), asks());
        byte[] descending = SnapshotCodec.encode(OUTPUT_STATE, 1, 2, 3, wallets(3, 2, 1), bids(), asks());

        assertArrayEquals(ascending, descending);
    }

    @Test
    void ordersComeBackBestBidFirstThenBestAskFirstInQueueOrder() {
        Snapshot snapshot = SnapshotCodec.decode(SnapshotCodec.encode(OUTPUT_STATE, 0, 0, 0, Map.of(), bids(), asks()));

        assertEquals(
                List.of(
                        List.of(5L, Side.BUY, 101L, 50L),
                        List.of(3L, Side.BUY, 100L, 30L),
                        List.of(4L, Side.BUY, 100L, 40L),
                        List.of(6L, Side.SELL, 102L, 60L),
                        List.of(7L, Side.SELL, 103L, 70L)),
                snapshot.orders().stream()
                        .map(o -> List.of(o.id(), o.side(), o.price(), o.quantity()))
                        .toList());
    }

    @Test
    void aChangedByteIsRejected() {
        byte[] encoded = SnapshotCodec.encode(OUTPUT_STATE, 77, 5, 9, wallets(1), bids(), asks());

        for (int i = 0; i < encoded.length; i++) {
            byte[] corrupt = encoded.clone();
            corrupt[i] ^= 0x01;
            assertThrows(IllegalArgumentException.class, () -> SnapshotCodec.decode(corrupt));
        }
    }

    @Test
    void aTruncatedSnapshotIsRejected() {
        byte[] encoded = SnapshotCodec.encode(OUTPUT_STATE, 77, 5, 9, wallets(1), bids(), asks());

        for (int length = 0; length < encoded.length; length++) {
            byte[] truncated = Arrays.copyOf(encoded, length);
            assertThrows(IllegalArgumentException.class, () -> SnapshotCodec.decode(truncated));
        }
    }

    @Test
    void anUnknownVersionWithAValidChecksumIsRejected() {
        byte[] encoded = SnapshotCodec.encode(OUTPUT_STATE, 77, 5, 9, wallets(1), bids(), asks());
        encoded[0] = 2;
        CRC32 crc = new CRC32();
        crc.update(encoded, 0, encoded.length - 4);
        ByteBuffer.wrap(encoded).putInt(encoded.length - 4, (int) crc.getValue());

        var thrown = assertThrows(IllegalArgumentException.class, () -> SnapshotCodec.decode(encoded));
        assertEquals("unsupported snapshot version: 2", thrown.getMessage());
    }

    private static Map<Long, Wallet> wallets(long... userIds) {
        Map<Long, Wallet> wallets = new LinkedHashMap<>();
        for (long userId : userIds) {
            wallets.put(userId, new Wallet(userId * 10, userId * 10 + 1, userId * 10 + 2, userId * 10 + 3));
        }
        return wallets;
    }

    private static NavigableMap<Long, Deque<Order>> bids() {
        NavigableMap<Long, Deque<Order>> bids = new TreeMap<>(Comparator.reverseOrder());
        bids.put(100L, level(order(3, Side.BUY, 100, 30), order(4, Side.BUY, 100, 40)));
        bids.put(101L, level(order(5, Side.BUY, 101, 50)));
        return bids;
    }

    private static NavigableMap<Long, Deque<Order>> asks() {
        NavigableMap<Long, Deque<Order>> asks = new TreeMap<>();
        asks.put(103L, level(order(7, Side.SELL, 103, 70)));
        asks.put(102L, level(order(6, Side.SELL, 102, 60)));
        return asks;
    }

    private static Order order(long id, Side side, long price, long quantity) {
        return new Order(id, id + 100, id + 1000, side, price, false, quantity);
    }

    private static Deque<Order> level(Order... orders) {
        return new ArrayDeque<>(List.of(orders));
    }
}
