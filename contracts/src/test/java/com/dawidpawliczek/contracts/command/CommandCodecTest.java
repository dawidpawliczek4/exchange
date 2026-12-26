package com.dawidpawliczek.contracts.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.dawidpawliczek.contracts.Asset;
import com.dawidpawliczek.contracts.SelfTradePrevention;
import com.dawidpawliczek.contracts.Side;
import org.junit.jupiter.api.Test;

class CommandCodecTest {

    @Test
    void commandRoundTrip() {
        var cmd = new PlaceOrderCommand(42, 1001, Side.BUY, 100, false, 5, SelfTradePrevention.CANCEL_TAKER);
        assertEquals(cmd, CommandCodec.decode(CommandCodec.encode(cmd)));
    }

    @Test
    void commandRoundTripSellMarket() {
        var cmd = new PlaceOrderCommand(7, 1002, Side.SELL, 0, true, 99, SelfTradePrevention.CANCEL_BOTH);
        assertEquals(cmd, CommandCodec.decode(CommandCodec.encode(cmd)));
    }

    @Test
    void placeCommandIs36Bytes() {
        assertEquals(
                36,
                CommandCodec.encode(
                                new PlaceOrderCommand(1, 2, Side.BUY, 3, false, 4, SelfTradePrevention.CANCEL_MAKER))
                        .length);
    }

    @Test
    void cancelCommandRoundTrip() {
        var cmd = new CancelOrderCommand(42, 99);
        assertEquals(cmd, CommandCodec.decode(CommandCodec.encode(cmd)));
    }

    @Test
    void depositCommandRoundTrip() {
        var cmd = new DepositCommand(42, 7, Asset.QUOTE, 99);
        assertEquals(cmd, CommandCodec.decode(CommandCodec.encode(cmd)));
    }

    @Test
    void depositCommandRoundTripBase() {
        var cmd = new DepositCommand(42, 8, Asset.BASE, 99);
        assertEquals(cmd, CommandCodec.decode(CommandCodec.encode(cmd)));
    }

    @Test
    void rejectsUnknownSelfTradePrevention() {
        var encoded = CommandCodec.encode(
                new PlaceOrderCommand(1, 2, Side.BUY, 3, false, 4, SelfTradePrevention.CANCEL_MAKER));
        encoded[encoded.length - 1] = 3;
        assertThrows(IllegalArgumentException.class, () -> CommandCodec.decode(encoded));
    }

    @Test
    void rejectsUnknownCommandType() {
        var stale = new byte[17];
        stale[0] = 9;
        assertThrows(IllegalArgumentException.class, () -> CommandCodec.decode(stale));
    }
}
