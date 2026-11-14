package com.dawidpawliczek.contracts.event;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.dawidpawliczek.contracts.Asset;
import com.dawidpawliczek.contracts.Liquidity;
import com.dawidpawliczek.contracts.RejectReason;
import com.dawidpawliczek.contracts.Side;
import java.util.HexFormat;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class AccountEventLayoutTest {

    private static final HexFormat HEX = HexFormat.of();

    static Stream<Arguments> fixtures() {
        return Stream.of(
                Arguments.of(
                        "deposit accepted, quote",
                        new DepositAccepted(
                                0x1112131415161718L,
                                0x2122232425262728L,
                                0x3132333435363738L,
                                0x4142434445464748L,
                                Asset.QUOTE,
                                0x5152535455565758L),
                        """
                        1112131415161718
                        2122232425262728
                        00
                        3132333435363738
                        4142434445464748
                        00
                        5152535455565758
                        """),
                Arguments.of(
                        "deposit accepted, base",
                        new DepositAccepted(
                                0x1112131415161718L,
                                0x2122232425262728L,
                                0x3132333435363738L,
                                0x4142434445464748L,
                                Asset.BASE,
                                0x5152535455565758L),
                        """
                        1112131415161718
                        2122232425262728
                        00
                        3132333435363738
                        4142434445464748
                        01
                        5152535455565758
                        """),
                Arguments.of(
                        "deposit rejected, quote",
                        new DepositRejected(
                                0x1112131415161718L,
                                0x2122232425262728L,
                                0x3132333435363738L,
                                0x4142434445464748L,
                                Asset.QUOTE,
                                0x5152535455565758L),
                        """
                        1112131415161718
                        2122232425262728
                        01
                        3132333435363738
                        4142434445464748
                        00
                        5152535455565758
                        """),
                Arguments.of(
                        "order rejected, nsf",
                        new OrderRejected(
                                0x1112131415161718L,
                                0x2122232425262728L,
                                0x3132333435363738L,
                                0x4142434445464748L,
                                RejectReason.NSF),
                        """
                        1112131415161718
                        2122232425262728
                        02
                        3132333435363738
                        4142434445464748
                        00
                        """),
                Arguments.of(
                        "order rejected, duplicate client order id",
                        new OrderRejected(
                                0x1112131415161718L,
                                0x2122232425262728L,
                                0x3132333435363738L,
                                0x4142434445464748L,
                                RejectReason.DUPLICATE_CLIENT_ORDER_ID),
                        """
                        1112131415161718
                        2122232425262728
                        02
                        3132333435363738
                        4142434445464748
                        01
                        """),
                Arguments.of(
                        "order rejected, invalid order",
                        new OrderRejected(
                                0x1112131415161718L,
                                0x2122232425262728L,
                                0x3132333435363738L,
                                0x4142434445464748L,
                                RejectReason.INVALID_ORDER),
                        """
                        1112131415161718
                        2122232425262728
                        02
                        3132333435363738
                        4142434445464748
                        02
                        """),
                Arguments.of(
                        "order accepted, sell limit",
                        new OrderAccepted(
                                0x1112131415161718L,
                                0x2122232425262728L,
                                0x3132333435363738L,
                                0x4142434445464748L,
                                0x5152535455565758L,
                                Side.SELL,
                                0x6162636465666768L,
                                false,
                                0x7172737475767778L),
                        """
                        1112131415161718
                        2122232425262728
                        03
                        3132333435363738
                        4142434445464748
                        5152535455565758
                        00
                        6162636465666768
                        00
                        7172737475767778
                        """),
                Arguments.of(
                        "order accepted, buy market",
                        new OrderAccepted(
                                0x1112131415161718L,
                                0x2122232425262728L,
                                0x3132333435363738L,
                                0x4142434445464748L,
                                0x5152535455565758L,
                                Side.BUY,
                                0x6162636465666768L,
                                true,
                                0x7172737475767778L),
                        """
                        1112131415161718
                        2122232425262728
                        03
                        3132333435363738
                        4142434445464748
                        5152535455565758
                        01
                        6162636465666768
                        01
                        7172737475767778
                        """),
                Arguments.of(
                        "cancel rejected",
                        new CancelRejected(
                                0x1112131415161718L, 0x2122232425262728L, 0x3132333435363738L, 0x4142434445464748L),
                        """
                        1112131415161718
                        2122232425262728
                        04
                        3132333435363738
                        4142434445464748
                        """),
                Arguments.of(
                        "order filled, sell maker",
                        new OrderFilled(
                                0x1112131415161718L,
                                0x2122232425262728L,
                                0x3132333435363738L,
                                0x4142434445464748L,
                                0x5152535455565758L,
                                Side.SELL,
                                Liquidity.MAKER,
                                0x6162636465666768L,
                                0x7172737475767778L),
                        """
                        1112131415161718
                        2122232425262728
                        05
                        3132333435363738
                        4142434445464748
                        5152535455565758
                        00
                        00
                        6162636465666768
                        7172737475767778
                        """),
                Arguments.of(
                        "order filled, buy taker",
                        new OrderFilled(
                                0x1112131415161718L,
                                0x2122232425262728L,
                                0x3132333435363738L,
                                0x4142434445464748L,
                                0x5152535455565758L,
                                Side.BUY,
                                Liquidity.TAKER,
                                0x6162636465666768L,
                                0x7172737475767778L),
                        """
                        1112131415161718
                        2122232425262728
                        05
                        3132333435363738
                        4142434445464748
                        5152535455565758
                        01
                        01
                        6162636465666768
                        7172737475767778
                        """),
                Arguments.of(
                        "order cancelled",
                        new OrderCancelled(
                                0x1112131415161718L,
                                0x2122232425262728L,
                                0x3132333435363738L,
                                0x4142434445464748L,
                                0x5152535455565758L,
                                0x6162636465666768L),
                        """
                        1112131415161718
                        2122232425262728
                        06
                        3132333435363738
                        4142434445464748
                        5152535455565758
                        6162636465666768
                        """),
                Arguments.of(
                        "order expired",
                        new OrderExpired(
                                0x1112131415161718L,
                                0x2122232425262728L,
                                0x3132333435363738L,
                                0x4142434445464748L,
                                0x5152535455565758L,
                                0x6162636465666768L),
                        """
                        1112131415161718
                        2122232425262728
                        07
                        3132333435363738
                        4142434445464748
                        5152535455565758
                        6162636465666768
                        """),
                Arguments.of(
                        "balance changed, quote",
                        new BalanceChanged(
                                0x1112131415161718L,
                                0x2122232425262728L,
                                0x3132333435363738L,
                                Asset.QUOTE,
                                0x4142434445464748L,
                                0x5152535455565758L),
                        """
                        1112131415161718
                        2122232425262728
                        08
                        3132333435363738
                        00
                        4142434445464748
                        5152535455565758
                        """),
                Arguments.of(
                        "balance changed, base",
                        new BalanceChanged(
                                0x1112131415161718L,
                                0x2122232425262728L,
                                0x3132333435363738L,
                                Asset.BASE,
                                0x4142434445464748L,
                                0x5152535455565758L),
                        """
                        1112131415161718
                        2122232425262728
                        08
                        3132333435363738
                        01
                        4142434445464748
                        5152535455565758
                        """));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fixtures")
    void encodesToPinnedBytes(String name, AccountEvent event, String layout) {
        assertEquals(pinned(layout), HEX.formatHex(AccountEventCodec.encode(event)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fixtures")
    void decodesPinnedBytes(String name, AccountEvent event, String layout) {
        assertEquals(event, AccountEventCodec.decode(HEX.parseHex(pinned(layout))));
    }

    private static String pinned(String layout) {
        return layout.replaceAll("\\s", "");
    }
}
