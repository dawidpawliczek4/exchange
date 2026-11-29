package com.dawidpawliczek.engine.wire;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.dawidpawliczek.contracts.Side;
import com.dawidpawliczek.engine.domain.Order;
import com.dawidpawliczek.engine.domain.Wallet;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;

class SnapshotLayoutTest {

    private static final HexFormat HEX = HexFormat.of();

    private static final byte[] OUTPUT_STATE = {(byte) 0xa1, (byte) 0xa2, (byte) 0xa3};
    private static final long NEXT_ORDER_ID = 0x1112131415161718L;
    private static final long SOURCE_WATERMARK = 0x2122232425262728L;
    private static final long WAL_POSITION = 0x7f7e7d7c7b7a7978L;

    private static final long LOWER_USER = 0x3132333435363738L;
    private static final long HIGHER_USER = 0x3a3b3c3d3e3f3031L;

    private static final long BEST_BID = 0x6162636465666768L;
    private static final long SECOND_BID = 0x6062636465666768L;
    private static final long BEST_ASK = 0x6962636465666768L;

    private static final String FULL_BODY = """
            01
            00000003
            a1a2a3
            1112131415161718
            2122232425262728
            0000000000000002
            3132333435363738 4142434445464748 5152535455565758 6162636465666768 7172737475767778
            3a3b3c3d3e3f3031 4a4b4c4d4e4f4041 5a5b5c5d5e5f5051 6a6b6c6d6e6f6061 7a7b7c7d7e7f7071
            0000000000000004
            0101010101010101 0202020202020202 0303030303030303 01 6162636465666768 0404040404040404
            1111111111111111 1212121212121212 1313131313131313 01 6062636465666768 1414141414141414
            2121212121212121 2222222222222222 2323232323232323 01 6062636465666768 2424242424242424
            3131313131313131 3232323232323232 3333333333333333 00 6962636465666768 3434343434343434
            7f7e7d7c7b7a7978
            """;

    private static final String EMPTY = """
            01
            00000000
            0000000000000000
            0000000000000000
            0000000000000000
            0000000000000000
            0000000000000000
            6516bfe8
            """;

    @Test
    void encodesFullStateToPinnedBytes() {
        assertEquals(withCrc(FULL_BODY), HEX.formatHex(encodeFull()));
    }

    @Test
    void decodesPinnedFullState() {
        Snapshot snapshot = SnapshotCodec.decode(HEX.parseHex(withCrc(FULL_BODY)));

        assertArrayEquals(OUTPUT_STATE, snapshot.outputState());
        assertEquals(NEXT_ORDER_ID, snapshot.nextOrderId());
        assertEquals(SOURCE_WATERMARK, snapshot.sourceWatermark());
        assertEquals(WAL_POSITION, snapshot.walPosition());
        assertEquals(
                List.of(
                        new Snapshot.WalletBalance(
                                LOWER_USER,
                                0x4142434445464748L,
                                0x5152535455565758L,
                                0x6162636465666768L,
                                0x7172737475767778L),
                        new Snapshot.WalletBalance(
                                HIGHER_USER,
                                0x4a4b4c4d4e4f4041L,
                                0x5a5b5c5d5e5f5051L,
                                0x6a6b6c6d6e6f6061L,
                                0x7a7b7c7d7e7f7071L)),
                snapshot.wallets());
        assertEquals(
                List.of(
                        List.of(
                                0x0101010101010101L,
                                0x0202020202020202L,
                                0x0303030303030303L,
                                Side.BUY,
                                BEST_BID,
                                false,
                                0x0404040404040404L),
                        List.of(
                                0x1111111111111111L,
                                0x1212121212121212L,
                                0x1313131313131313L,
                                Side.BUY,
                                SECOND_BID,
                                false,
                                0x1414141414141414L),
                        List.of(
                                0x2121212121212121L,
                                0x2222222222222222L,
                                0x2323232323232323L,
                                Side.BUY,
                                SECOND_BID,
                                false,
                                0x2424242424242424L),
                        List.of(
                                0x3131313131313131L,
                                0x3232323232323232L,
                                0x3333333333333333L,
                                Side.SELL,
                                BEST_ASK,
                                false,
                                0x3434343434343434L)),
                snapshot.orders().stream().map(SnapshotLayoutTest::comparable).toList());
    }

    @Test
    void encodesEmptyStateToPinnedBytes() {
        byte[] encoded = SnapshotCodec.encode(new byte[0], 0, 0, 0, Map.of(), new TreeMap<>(), new TreeMap<>());

        assertEquals(pinned(EMPTY), HEX.formatHex(encoded));
    }

    @Test
    void decodesPinnedEmptyState() {
        Snapshot snapshot = SnapshotCodec.decode(HEX.parseHex(pinned(EMPTY)));

        assertEquals(0, snapshot.outputState().length);
        assertEquals(0, snapshot.nextOrderId());
        assertEquals(0, snapshot.sourceWatermark());
        assertEquals(0, snapshot.walPosition());
        assertEquals(List.of(), snapshot.wallets());
        assertEquals(List.of(), snapshot.orders());
    }

    private static byte[] encodeFull() {
        Map<Long, Wallet> wallets = new HashMap<>();
        wallets.put(
                HIGHER_USER,
                new Wallet(0x4a4b4c4d4e4f4041L, 0x5a5b5c5d5e5f5051L, 0x6a6b6c6d6e6f6061L, 0x7a7b7c7d7e7f7071L));
        wallets.put(
                LOWER_USER,
                new Wallet(0x4142434445464748L, 0x5152535455565758L, 0x6162636465666768L, 0x7172737475767778L));

        NavigableMap<Long, Deque<Order>> bids = new TreeMap<>(Comparator.reverseOrder());
        bids.put(
                SECOND_BID,
                level(
                        new Order(
                                0x1111111111111111L,
                                0x1212121212121212L,
                                0x1313131313131313L,
                                Side.BUY,
                                SECOND_BID,
                                false,
                                0x1414141414141414L),
                        new Order(
                                0x2121212121212121L,
                                0x2222222222222222L,
                                0x2323232323232323L,
                                Side.BUY,
                                SECOND_BID,
                                false,
                                0x2424242424242424L)));
        bids.put(
                BEST_BID,
                level(new Order(
                        0x0101010101010101L,
                        0x0202020202020202L,
                        0x0303030303030303L,
                        Side.BUY,
                        BEST_BID,
                        false,
                        0x0404040404040404L)));

        NavigableMap<Long, Deque<Order>> asks = new TreeMap<>();
        asks.put(
                BEST_ASK,
                level(new Order(
                        0x3131313131313131L,
                        0x3232323232323232L,
                        0x3333333333333333L,
                        Side.SELL,
                        BEST_ASK,
                        false,
                        0x3434343434343434L)));

        return SnapshotCodec.encode(OUTPUT_STATE, NEXT_ORDER_ID, SOURCE_WATERMARK, WAL_POSITION, wallets, bids, asks);
    }

    private static Deque<Order> level(Order... orders) {
        return new ArrayDeque<>(List.of(orders));
    }

    private static Object comparable(Order o) {
        return List.of(o.id(), o.userId(), o.clientOrderId(), o.side(), o.price(), o.isMarket(), o.quantity());
    }

    private static String withCrc(String body) {
        byte[] bytes = HEX.parseHex(pinned(body));
        CRC32 crc = new CRC32();
        crc.update(bytes);
        return pinned(body) + HEX.toHexDigits((int) crc.getValue());
    }

    private static String pinned(String layout) {
        return layout.replaceAll("\\s", "");
    }
}
