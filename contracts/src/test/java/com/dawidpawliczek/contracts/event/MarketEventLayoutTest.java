package com.dawidpawliczek.contracts.event;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.dawidpawliczek.contracts.Side;
import java.util.HexFormat;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class MarketEventLayoutTest {

    private static final HexFormat HEX = HexFormat.of();

    static Stream<Arguments> fixtures() {
        return Stream.of(
                Arguments.of(
                        "trade, sell taker",
                        new TradeEvent(
                                0x1112131415161718L,
                                0x2122232425262728L,
                                0x3132333435363738L,
                                0x4142434445464748L,
                                Side.SELL,
                                0x5152535455565758L,
                                0x6162636465666768L),
                        """
                        1112131415161718
                        2122232425262728
                        00
                        3132333435363738
                        4142434445464748
                        00
                        5152535455565758
                        6162636465666768
                        """),
                Arguments.of(
                        "trade, buy taker",
                        new TradeEvent(
                                0x1112131415161718L,
                                0x2122232425262728L,
                                0x3132333435363738L,
                                0x4142434445464748L,
                                Side.BUY,
                                0x5152535455565758L,
                                0x6162636465666768L),
                        """
                        1112131415161718
                        2122232425262728
                        00
                        3132333435363738
                        4142434445464748
                        01
                        5152535455565758
                        6162636465666768
                        """),
                Arguments.of(
                        "deleted",
                        new OrderDeleted(0x1112131415161718L, 0x2122232425262728L, 0x3132333435363738L),
                        """
                        1112131415161718
                        2122232425262728
                        01
                        3132333435363738
                        """),
                Arguments.of(
                        "added, sell",
                        new OrderAdded(
                                0x1112131415161718L,
                                0x2122232425262728L,
                                0x3132333435363738L,
                                Side.SELL,
                                0x4142434445464748L,
                                0x5152535455565758L),
                        """
                        1112131415161718
                        2122232425262728
                        02
                        3132333435363738
                        00
                        4142434445464748
                        5152535455565758
                        """),
                Arguments.of(
                        "added, buy",
                        new OrderAdded(
                                0x1112131415161718L,
                                0x2122232425262728L,
                                0x3132333435363738L,
                                Side.BUY,
                                0x4142434445464748L,
                                0x5152535455565758L),
                        """
                        1112131415161718
                        2122232425262728
                        02
                        3132333435363738
                        01
                        4142434445464748
                        5152535455565758
                        """));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fixtures")
    void encodesToPinnedBytes(String name, MarketEvent event, String layout) {
        assertEquals(pinned(layout), HEX.formatHex(MarketEventCodec.encode(event)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fixtures")
    void decodesPinnedBytes(String name, MarketEvent event, String layout) {
        assertEquals(event, MarketEventCodec.decode(HEX.parseHex(pinned(layout))));
    }

    private static String pinned(String layout) {
        return layout.replaceAll("\\s", "");
    }
}
