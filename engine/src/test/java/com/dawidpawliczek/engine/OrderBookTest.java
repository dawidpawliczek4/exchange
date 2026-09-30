package com.dawidpawliczek.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dawidpawliczek.contracts.Side;
import com.dawidpawliczek.engine.domain.Order;
import com.dawidpawliczek.engine.domain.OrderBook;
import com.dawidpawliczek.engine.fact.Expired;
import com.dawidpawliczek.engine.fact.Matched;
import com.dawidpawliczek.engine.fact.Rested;
import java.util.List;
import org.junit.jupiter.api.Test;

public class OrderBookTest {

    @Test
    void testLimitSellThenLimitBuy() {
        var ob = new OrderBook();

        var S1 = new Order(1, 10, 1, Side.SELL, 100, false, 10);
        var S2 = new Order(2, 20, 2, Side.SELL, 101, false, 8);

        var B1 = new Order(3, 30, 3, Side.BUY, 100, false, 4);
        var B2 = new Order(4, 40, 4, Side.BUY, 101, false, 9);

        assertEquals(List.of(new Rested(1, 10, 1, Side.SELL, 100, 10)), ob.submit(S1));
        assertEquals(List.of(new Rested(2, 20, 2, Side.SELL, 101, 8)), ob.submit(S2));

        var expectedB1Trades = List.of(new Matched(1, 10, 1, 3, 30, 3, Side.BUY, 100, 4));
        var B1Trades = ob.submit(B1);
        assertEquals(expectedB1Trades, B1Trades);

        var expectedb2Trades = List.of(
                new Matched(1, 10, 1, 4, 40, 4, Side.BUY, 100, 6), new Matched(2, 20, 2, 4, 40, 4, Side.BUY, 101, 3));
        var b2Trades = ob.submit(B2);
        assertEquals(expectedb2Trades, b2Trades);
    }

    @Test
    void testCorrectQueueOrder() {
        var ob = new OrderBook();

        var S1 = new Order(1, 10, 1, Side.SELL, 100, false, 10);
        var S2 = new Order(2, 20, 2, Side.SELL, 100, false, 10);
        ob.submit(S1);
        ob.submit(S2);

        var b1 = new Order(3, 30, 3, Side.BUY, 100, false, 12);
        var result = ob.submit(b1);

        var expectedb2 = List.of(
                new Matched(1, 10, 1, 3, 30, 3, Side.BUY, 100, 10), new Matched(2, 20, 2, 3, 30, 3, Side.BUY, 100, 2));
        assertEquals(expectedb2, result);
    }

    @Test
    void testMarketOrder() {
        var ob = new OrderBook();

        var S1 = new Order(1, 10, 1, Side.SELL, 100, false, 10);
        var S2 = new Order(2, 20, 2, Side.SELL, 100, false, 10);
        ob.submit(S1);
        ob.submit(S2);

        var b1 = new Order(3, 30, 3, Side.BUY, 1, true, 12);
        var result = ob.submit(b1);
        var expectedb2 = List.of(
                new Matched(1, 10, 1, 3, 30, 3, Side.BUY, 100, 10), new Matched(2, 20, 2, 3, 30, 3, Side.BUY, 100, 2));

        assertEquals(expectedb2, result);
    }

    @Test
    void marketBuyRemainderExpiresInsteadOfResting() {
        var ob = new OrderBook();
        ob.submit(new Order(1, 10, 1, Side.SELL, 100, false, 5));

        var facts = ob.submit(new Order(2, 30, 2, Side.BUY, 0, true, 8));
        assertEquals(
                List.of(new Matched(1, 10, 1, 2, 30, 2, Side.BUY, 100, 5), new Expired(2, 30, 2, Side.BUY, 3)), facts);

        assertEquals(
                List.of(new Rested(3, 40, 3, Side.SELL, 1, 1)), ob.submit(new Order(3, 40, 3, Side.SELL, 1, false, 1)));
    }

    @Test
    void marketSellRemainderExpiresInsteadOfResting() {
        var ob = new OrderBook();
        ob.submit(new Order(1, 10, 1, Side.BUY, 100, false, 5));

        var facts = ob.submit(new Order(2, 30, 2, Side.SELL, 0, true, 8));
        assertEquals(
                List.of(new Matched(1, 10, 1, 2, 30, 2, Side.SELL, 100, 5), new Expired(2, 30, 2, Side.SELL, 3)),
                facts);

        assertEquals(
                List.of(new Rested(3, 40, 3, Side.BUY, Long.MAX_VALUE, 1)),
                ob.submit(new Order(3, 40, 3, Side.BUY, Long.MAX_VALUE, false, 1)));
    }

    @Test
    void marketOrderIntoAnEmptySideExpiresWhole() {
        var ob = new OrderBook();

        assertEquals(List.of(new Expired(1, 30, 1, Side.BUY, 8)), ob.submit(new Order(1, 30, 1, Side.BUY, 0, true, 8)));
    }

    @Test
    void partialFillRestsTheRemainderAfterItsMatches() {
        var ob = new OrderBook();
        ob.submit(new Order(1, 10, 1, Side.SELL, 100, false, 5));

        assertEquals(
                List.of(new Matched(1, 10, 1, 2, 30, 7, Side.BUY, 100, 5), new Rested(2, 30, 7, Side.BUY, 101, 3)),
                ob.submit(new Order(2, 30, 7, Side.BUY, 101, false, 8)));
    }

    @Test
    void testMatchCarriesUserIdsClientOrderIdsAndTakerSide() {
        var ob = new OrderBook();

        // maker: user 10 sells, taker: user 30 buys
        var maker = new Order(1, 10, 11, Side.SELL, 100, false, 5);
        var taker = new Order(2, 30, 22, Side.BUY, 100, false, 5);

        ob.submit(maker);
        var matches = ob.submit(taker);

        assertEquals(1, matches.size());
        var t = (Matched) matches.getFirst();
        assertEquals(1, t.makerOrderId());
        assertEquals(10, t.makerUserId());
        assertEquals(11, t.makerClientOrderId());
        assertEquals(2, t.takerOrderId());
        assertEquals(30, t.takerUserId());
        assertEquals(22, t.takerClientOrderId());
        assertEquals(Side.BUY, t.takerSide());
        assertEquals(100, t.price());
        assertEquals(5, t.quantity());
    }

    @Test
    void testSelfTradeKeepsBothUserIds() {
        var ob = new OrderBook();

        // same user (42) on both sides — engine doesn't block it, just records both
        var ask = new Order(1, 42, 1, Side.SELL, 100, false, 3);
        var bid = new Order(2, 42, 2, Side.BUY, 100, false, 3);

        ob.submit(ask);
        var trades = ob.submit(bid);

        assertEquals(List.of(new Matched(1, 42, 1, 2, 42, 2, Side.BUY, 100, 3)), trades);
    }

    @Test
    void cancelRemovesRestingSell() {
        var ob = new OrderBook();
        ob.submit(new Order(1, 10, 1, Side.SELL, 100, false, 10));

        assertEquals(1, ob.cancel(10, 1).id());

        assertEquals(
                List.of(new Rested(2, 30, 2, Side.BUY, 100, 10)),
                ob.submit(new Order(2, 30, 2, Side.BUY, 100, false, 10)));
    }

    @Test
    void cancelRemovesRestingBid() {
        var ob = new OrderBook();
        ob.submit(new Order(1, 10, 1, Side.BUY, 100, false, 10));

        assertEquals(1, ob.cancel(10, 1).id());

        assertEquals(
                List.of(new Rested(2, 30, 2, Side.SELL, 100, 10)),
                ob.submit(new Order(2, 30, 2, Side.SELL, 100, false, 10)));
    }

    @Test
    void cancelKeepsOtherOrdersOnTheSameLevel() {
        var ob = new OrderBook();
        ob.submit(new Order(1, 10, 1, Side.SELL, 100, false, 10));
        ob.submit(new Order(2, 20, 7, Side.SELL, 100, false, 3));

        ob.cancel(10, 1);

        var trades = ob.submit(new Order(3, 30, 3, Side.BUY, 100, false, 10));
        assertEquals(
                List.of(new Matched(2, 20, 7, 3, 30, 3, Side.BUY, 100, 3), new Rested(3, 30, 3, Side.BUY, 100, 7)),
                trades);
    }

    @Test
    void cancelOfUnknownClientOrderIdReturnsNothing() {
        var ob = new OrderBook();

        assertNull(ob.cancel(10, 999));
    }

    @Test
    void cancelByNonOwnerFindsNothingAndOrderStays() {
        var ob = new OrderBook();
        ob.submit(new Order(1, 10, 1, Side.SELL, 100, false, 10));

        assertNull(ob.cancel(99, 1));

        var trades = ob.submit(new Order(2, 30, 2, Side.BUY, 100, false, 10));
        assertEquals(List.of(new Matched(1, 10, 1, 2, 30, 2, Side.BUY, 100, 10)), trades);
    }

    @Test
    void cancelRemovesRemainderAfterPartialFill() {
        var ob = new OrderBook();
        ob.submit(new Order(1, 10, 1, Side.SELL, 100, false, 10));
        ob.submit(new Order(2, 30, 2, Side.BUY, 100, false, 4));

        var cancelled = ob.cancel(10, 1);
        assertEquals(1, cancelled.id());
        assertEquals(6, cancelled.quantity());

        assertEquals(
                List.of(new Rested(3, 40, 3, Side.BUY, 100, 6)),
                ob.submit(new Order(3, 40, 3, Side.BUY, 100, false, 6)));
    }

    @Test
    void restingOrderIsOpenUntilFullyFilled() {
        var ob = new OrderBook();
        ob.submit(new Order(1, 10, 5, Side.SELL, 100, false, 10));
        assertTrue(ob.isOpen(10, 5));
        assertFalse(ob.isOpen(11, 5));

        ob.submit(new Order(2, 30, 6, Side.BUY, 100, false, 4));
        assertTrue(ob.isOpen(10, 5));

        ob.submit(new Order(3, 30, 7, Side.BUY, 100, false, 6));
        assertFalse(ob.isOpen(10, 5));
    }

    @Test
    void cancelledOrderIsNoLongerOpen() {
        var ob = new OrderBook();
        ob.submit(new Order(1, 10, 5, Side.BUY, 100, false, 10));

        ob.cancel(10, 5);

        assertFalse(ob.isOpen(10, 5));
    }

    @Test
    void ordersThatNeverRestAreNeverOpen() {
        var ob = new OrderBook();
        ob.submit(new Order(1, 10, 1, Side.SELL, 100, false, 10));

        ob.submit(new Order(2, 30, 2, Side.BUY, 100, false, 4));
        ob.submit(new Order(3, 30, 3, Side.BUY, 0, true, 20));

        assertFalse(ob.isOpen(30, 2));
        assertFalse(ob.isOpen(30, 3));
    }
}
