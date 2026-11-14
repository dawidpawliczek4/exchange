package com.dawidpawliczek.engine.wire;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.dawidpawliczek.contracts.Asset;
import com.dawidpawliczek.contracts.Side;
import com.dawidpawliczek.engine.domain.Order;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class WalLayoutTest {

    private static final HexFormat HEX = HexFormat.of();

    static Stream<Arguments> fixtures() {
        return Stream.of(
                Arguments.of(
                        "cancel",
                        new CancelRecord(
                                0x3132333435363738L, 0x4142434445464748L, 0x1112131415161718L, 0x2122232425262728L),
                        """
                        00
                        1112131415161718
                        2122232425262728
                        3132333435363738
                        4142434445464748
                        """),
                Arguments.of(
                        "place, sell limit",
                        new PlaceRecord(
                                new Order(
                                        0x3132333435363738L,
                                        0x4142434445464748L,
                                        0x5152535455565758L,
                                        Side.SELL,
                                        0x6162636465666768L,
                                        false,
                                        0x7172737475767778L),
                                0x1112131415161718L,
                                0x2122232425262728L),
                        """
                        01
                        1112131415161718
                        2122232425262728
                        3132333435363738
                        4142434445464748
                        5152535455565758
                        00
                        6162636465666768
                        00
                        7172737475767778
                        """),
                Arguments.of(
                        "place, buy market",
                        new PlaceRecord(
                                new Order(
                                        0x3132333435363738L,
                                        0x4142434445464748L,
                                        0x5152535455565758L,
                                        Side.BUY,
                                        0x6162636465666768L,
                                        true,
                                        0x7172737475767778L),
                                0x1112131415161718L,
                                0x2122232425262728L),
                        """
                        01
                        1112131415161718
                        2122232425262728
                        3132333435363738
                        4142434445464748
                        5152535455565758
                        01
                        6162636465666768
                        01
                        7172737475767778
                        """),
                Arguments.of(
                        "deposit, quote",
                        new DepositRecord(
                                0x3132333435363738L,
                                0x4142434445464748L,
                                Asset.QUOTE,
                                0x5152535455565758L,
                                0x1112131415161718L,
                                0x2122232425262728L),
                        """
                        02
                        1112131415161718
                        2122232425262728
                        3132333435363738
                        4142434445464748
                        00
                        5152535455565758
                        """),
                Arguments.of(
                        "deposit, base",
                        new DepositRecord(
                                0x3132333435363738L,
                                0x4142434445464748L,
                                Asset.BASE,
                                0x5152535455565758L,
                                0x1112131415161718L,
                                0x2122232425262728L),
                        """
                        02
                        1112131415161718
                        2122232425262728
                        3132333435363738
                        4142434445464748
                        01
                        5152535455565758
                        """));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fixtures")
    void encodesToPinnedBytes(String name, WalRecord record, String layout) {
        assertEquals(pinned(layout), HEX.formatHex(WalCodec.encode(record)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fixtures")
    void decodesPinnedBytes(String name, WalRecord record, String layout) {
        assertEquals(comparable(record), comparable(WalCodec.decode(HEX.parseHex(pinned(layout)))));
    }

    private static Object comparable(WalRecord record) {
        return switch (record) {
            case PlaceRecord p ->
                List.of(
                        p.order().id(),
                        p.order().userId(),
                        p.order().clientOrderId(),
                        p.order().side(),
                        p.order().price(),
                        p.order().isMarket(),
                        p.order().quantity(),
                        p.sourceOffset(),
                        p.timestamp());
            case CancelRecord c -> c;
            case DepositRecord d -> d;
        };
    }

    private static String pinned(String layout) {
        return layout.replaceAll("\\s", "");
    }
}
