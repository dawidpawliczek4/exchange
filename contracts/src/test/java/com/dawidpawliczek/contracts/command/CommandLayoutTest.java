package com.dawidpawliczek.contracts.command;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.dawidpawliczek.contracts.Asset;
import com.dawidpawliczek.contracts.SelfTradePrevention;
import com.dawidpawliczek.contracts.Side;
import java.util.HexFormat;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class CommandLayoutTest {

    private static final HexFormat HEX = HexFormat.of();

    static Stream<Arguments> fixtures() {
        return Stream.of(
                Arguments.of(
                        "place, sell limit",
                        new PlaceOrderCommand(
                                0x1112131415161718L,
                                0x2122232425262728L,
                                Side.SELL,
                                0x3132333435363738L,
                                false,
                                0x4142434445464748L,
                                SelfTradePrevention.CANCEL_MAKER),
                        """
                        00
                        1112131415161718
                        2122232425262728
                        00
                        3132333435363738
                        00
                        4142434445464748
                        00
                        """),
                Arguments.of(
                        "place, buy market",
                        new PlaceOrderCommand(
                                0x1112131415161718L,
                                0x2122232425262728L,
                                Side.BUY,
                                0x3132333435363738L,
                                true,
                                0x4142434445464748L,
                                SelfTradePrevention.CANCEL_TAKER),
                        """
                        00
                        1112131415161718
                        2122232425262728
                        01
                        3132333435363738
                        01
                        4142434445464748
                        01
                        """),
                Arguments.of(
                        "place, cancel both",
                        new PlaceOrderCommand(
                                0x1112131415161718L,
                                0x2122232425262728L,
                                Side.BUY,
                                0x3132333435363738L,
                                true,
                                0x4142434445464748L,
                                SelfTradePrevention.CANCEL_BOTH),
                        """
                        00
                        1112131415161718
                        2122232425262728
                        01
                        3132333435363738
                        01
                        4142434445464748
                        02
                        """),
                Arguments.of("cancel", new CancelOrderCommand(0x1112131415161718L, 0x2122232425262728L), """
                        01
                        1112131415161718
                        2122232425262728
                        """),
                Arguments.of(
                        "deposit, quote",
                        new DepositCommand(0x1112131415161718L, 0x2122232425262728L, Asset.QUOTE, 0x3132333435363738L),
                        """
                        02
                        1112131415161718
                        2122232425262728
                        00
                        3132333435363738
                        """),
                Arguments.of(
                        "deposit, base",
                        new DepositCommand(0x1112131415161718L, 0x2122232425262728L, Asset.BASE, 0x3132333435363738L),
                        """
                        02
                        1112131415161718
                        2122232425262728
                        01
                        3132333435363738
                        """));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fixtures")
    void encodesToPinnedBytes(String name, Command command, String layout) {
        assertEquals(pinned(layout), HEX.formatHex(CommandCodec.encode(command)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fixtures")
    void decodesPinnedBytes(String name, Command command, String layout) {
        assertEquals(command, CommandCodec.decode(HEX.parseHex(pinned(layout))));
    }

    private static String pinned(String layout) {
        return layout.replaceAll("\\s", "");
    }
}
