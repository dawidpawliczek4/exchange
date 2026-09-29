package com.dawidpawliczek.contracts.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.dawidpawliczek.contracts.Side;
import org.junit.jupiter.api.Test;

class MarketEventCodecTest {

    @Test
    void tradeEventRoundTrip() {
        var event = new TradeEvent(7, 1_700_000_000_000L, 1, 2, Side.BUY, 100, 5);
        assertEquals(event, MarketEventCodec.decode(MarketEventCodec.encode(event)));
    }

    @Test
    void orderDeletedRoundTrip() {
        var event = new OrderDeleted(8, 1_700_000_000_001L, 99);
        assertEquals(event, MarketEventCodec.decode(MarketEventCodec.encode(event)));
    }

    @Test
    void orderAddedRoundTrip() {
        var event = new OrderAdded(9, 1_700_000_000_002L, 3, Side.SELL, 101, 4);
        assertEquals(event, MarketEventCodec.decode(MarketEventCodec.encode(event)));
    }

    @Test
    void sizesPerType() {
        assertEquals(50, MarketEventCodec.encode(new TradeEvent(1, 0, 1, 2, Side.SELL, 100, 5)).length);
        assertEquals(25, MarketEventCodec.encode(new OrderDeleted(1, 0, 1)).length);
        assertEquals(42, MarketEventCodec.encode(new OrderAdded(1, 0, 1, Side.BUY, 100, 5)).length);
    }

    @Test
    void rejectsUnknownEventType() {
        var stale = new byte[17];
        stale[16] = 9;
        assertThrows(IllegalArgumentException.class, () -> MarketEventCodec.decode(stale));
    }
}
