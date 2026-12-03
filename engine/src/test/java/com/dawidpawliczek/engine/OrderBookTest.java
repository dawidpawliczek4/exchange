package com.dawidpawliczek.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dawidpawliczek.contracts.Side;
import com.dawidpawliczek.engine.domain.Order;
import com.dawidpawliczek.engine.domain.OrderBook;
import com.dawidpawliczek.engine.fact.Expired;
import com.dawidpawliczek.engine.fact.Matched;
import com.dawidpawliczek.engine.fact.Rested;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class OrderBookTest {

    private final OrderBook book = new OrderBook();

    @Nested
    class Matching {

        @Test
        void takesTheBestPriceFirstAcrossLevels() {
            assertEquals(
                    List.of(new Rested(1, 10, 1, Side.SELL, 100, 10)),
                    book.submit(new Order(1, 10, 1, Side.SELL, 100, false, 10)));
            assertEquals(
                    List.of(new Rested(2, 20, 2, Side.SELL, 101, 8)),
                    book.submit(new Order(2, 20, 2, Side.SELL, 101, false, 8)));

            assertEquals(
                    List.of(new Matched(1, 10, 1, 3, 30, 3, Side.BUY, 100, 4)),
                    book.submit(new Order(3, 30, 3, Side.BUY, 100, false, 4)));
            assertEquals(
                    List.of(
                            new Matched(1, 10, 1, 4, 40, 4, Side.BUY, 100, 6),
                            new Matched(2, 20, 2, 4, 40, 4, Side.BUY, 101, 3)),
                    book.submit(new Order(4, 40, 4, Side.BUY, 101, false, 9)));
        }

        @Test
        void isFifoWithinALevel() {
            book.submit(new Order(1, 10, 1, Side.SELL, 100, false, 10));
            book.submit(new Order(2, 20, 2, Side.SELL, 100, false, 10));

            assertEquals(
                    List.of(
                            new Matched(1, 10, 1, 3, 30, 3, Side.BUY, 100, 10),
                            new Matched(2, 20, 2, 3, 30, 3, Side.BUY, 100, 2)),
                    book.submit(new Order(3, 30, 3, Side.BUY, 100, false, 12)));
        }

        @Test
        void partialFillRestsTheRemainderAfterItsMatches() {
            book.submit(new Order(1, 10, 1, Side.SELL, 100, false, 5));

            assertEquals(
                    List.of(new Matched(1, 10, 1, 2, 30, 7, Side.BUY, 100, 5), new Rested(2, 30, 7, Side.BUY, 101, 3)),
                    book.submit(new Order(2, 30, 7, Side.BUY, 101, false, 8)));
        }

        @Test
        void carriesBothUserIdsClientOrderIdsAndTheTakerSide() {
            book.submit(new Order(1, 10, 11, Side.SELL, 100, false, 5));

            assertEquals(
                    List.of(new Matched(1, 10, 11, 2, 30, 22, Side.BUY, 100, 5)),
                    book.submit(new Order(2, 30, 22, Side.BUY, 100, false, 5)));
        }

        @Test
        void ofASelfTradeKeepsBothUserIds() {
            book.submit(new Order(1, 42, 1, Side.SELL, 100, false, 3));

            assertEquals(
                    List.of(new Matched(1, 42, 1, 2, 42, 2, Side.BUY, 100, 3)),
                    book.submit(new Order(2, 42, 2, Side.BUY, 100, false, 3)));
        }
    }

    @Nested
    class MarketOrders {

        @Test
        void buySweepsLevelsRegardlessOfItsPrice() {
            book.submit(new Order(1, 10, 1, Side.SELL, 100, false, 10));
            book.submit(new Order(2, 20, 2, Side.SELL, 100, false, 10));

            assertEquals(
                    List.of(
                            new Matched(1, 10, 1, 3, 30, 3, Side.BUY, 100, 10),
                            new Matched(2, 20, 2, 3, 30, 3, Side.BUY, 100, 2)),
                    book.submit(new Order(3, 30, 3, Side.BUY, 1, true, 12)));
        }

        @Test
        void buyRemainderExpiresInsteadOfResting() {
            book.submit(new Order(1, 10, 1, Side.SELL, 100, false, 5));

            assertEquals(
                    List.of(new Matched(1, 10, 1, 2, 30, 2, Side.BUY, 100, 5), new Expired(2, 30, 2, Side.BUY, 3)),
                    book.submit(new Order(2, 30, 2, Side.BUY, 0, true, 8)));
            assertEquals(
                    List.of(new Rested(3, 40, 3, Side.SELL, 1, 1)),
                    book.submit(new Order(3, 40, 3, Side.SELL, 1, false, 1)));
        }

        @Test
        void sellRemainderExpiresInsteadOfResting() {
            book.submit(new Order(1, 10, 1, Side.BUY, 100, false, 5));

            assertEquals(
                    List.of(new Matched(1, 10, 1, 2, 30, 2, Side.SELL, 100, 5), new Expired(2, 30, 2, Side.SELL, 3)),
                    book.submit(new Order(2, 30, 2, Side.SELL, 0, true, 8)));
            assertEquals(
                    List.of(new Rested(3, 40, 3, Side.BUY, Long.MAX_VALUE, 1)),
                    book.submit(new Order(3, 40, 3, Side.BUY, Long.MAX_VALUE, false, 1)));
        }

        @Test
        void intoAnEmptySideExpireWhole() {
            assertEquals(
                    List.of(new Expired(1, 30, 1, Side.BUY, 8)),
                    book.submit(new Order(1, 30, 1, Side.BUY, 0, true, 8)));
        }
    }

    @Nested
    class Cancels {

        @Test
        void removeARestingAsk() {
            book.submit(new Order(1, 10, 1, Side.SELL, 100, false, 10));

            assertEquals(1, book.cancel(10, 1).id());
            assertEquals(
                    List.of(new Rested(2, 30, 2, Side.BUY, 100, 10)),
                    book.submit(new Order(2, 30, 2, Side.BUY, 100, false, 10)));
        }

        @Test
        void removeARestingBid() {
            book.submit(new Order(1, 10, 1, Side.BUY, 100, false, 10));

            assertEquals(1, book.cancel(10, 1).id());
            assertEquals(
                    List.of(new Rested(2, 30, 2, Side.SELL, 100, 10)),
                    book.submit(new Order(2, 30, 2, Side.SELL, 100, false, 10)));
        }

        @Test
        void keepOtherOrdersOnTheSameLevel() {
            book.submit(new Order(1, 10, 1, Side.SELL, 100, false, 10));
            book.submit(new Order(2, 20, 7, Side.SELL, 100, false, 3));

            book.cancel(10, 1);

            assertEquals(
                    List.of(new Matched(2, 20, 7, 3, 30, 3, Side.BUY, 100, 3), new Rested(3, 30, 3, Side.BUY, 100, 7)),
                    book.submit(new Order(3, 30, 3, Side.BUY, 100, false, 10)));
        }

        @Test
        void ofUnknownClientOrderIdReturnNothing() {
            assertNull(book.cancel(10, 999));
        }

        @Test
        void byANonOwnerFindNothingAndTheOrderStays() {
            book.submit(new Order(1, 10, 1, Side.SELL, 100, false, 10));

            assertNull(book.cancel(99, 1));
            assertEquals(
                    List.of(new Matched(1, 10, 1, 2, 30, 2, Side.BUY, 100, 10)),
                    book.submit(new Order(2, 30, 2, Side.BUY, 100, false, 10)));
        }

        @Test
        void removeTheRemainderAfterAPartialFill() {
            book.submit(new Order(1, 10, 1, Side.SELL, 100, false, 10));
            book.submit(new Order(2, 30, 2, Side.BUY, 100, false, 4));

            var cancelled = book.cancel(10, 1);
            assertEquals(1, cancelled.id());
            assertEquals(6, cancelled.quantity());
            assertEquals(
                    List.of(new Rested(3, 40, 3, Side.BUY, 100, 6)),
                    book.submit(new Order(3, 40, 3, Side.BUY, 100, false, 6)));
        }
    }

    @Nested
    class OpenOrders {

        @Test
        void restingOrderIsOpenUntilFullyFilled() {
            book.submit(new Order(1, 10, 5, Side.SELL, 100, false, 10));
            assertTrue(book.isOpen(10, 5));
            assertFalse(book.isOpen(11, 5));

            book.submit(new Order(2, 30, 6, Side.BUY, 100, false, 4));
            assertTrue(book.isOpen(10, 5));

            book.submit(new Order(3, 30, 7, Side.BUY, 100, false, 6));
            assertFalse(book.isOpen(10, 5));
        }

        @Test
        void cancelledOrderIsNoLongerOpen() {
            book.submit(new Order(1, 10, 5, Side.BUY, 100, false, 10));

            book.cancel(10, 5);

            assertFalse(book.isOpen(10, 5));
        }

        @Test
        void ordersThatNeverRestAreNeverOpen() {
            book.submit(new Order(1, 10, 1, Side.SELL, 100, false, 10));

            book.submit(new Order(2, 30, 2, Side.BUY, 100, false, 4));
            book.submit(new Order(3, 30, 3, Side.BUY, 0, true, 20));

            assertFalse(book.isOpen(30, 2));
            assertFalse(book.isOpen(30, 3));
        }
    }

    @Nested
    class Restore {

        @Test
        void keepsTimePriorityWithinALevel() {
            book.restore(List.of(
                    new Order(1, 10, 1, Side.SELL, 100, false, 5), new Order(2, 20, 2, Side.SELL, 100, false, 5)));

            assertEquals(
                    List.of(
                            new Matched(1, 10, 1, 3, 30, 3, Side.BUY, 100, 5),
                            new Matched(2, 20, 2, 3, 30, 3, Side.BUY, 100, 2)),
                    book.submit(new Order(3, 30, 3, Side.BUY, 100, false, 7)));
            assertFalse(book.isOpen(10, 1));
            assertTrue(book.isOpen(20, 2));
        }

        @Test
        void failsOnANonEmptyBook() {
            book.submit(new Order(1, 10, 1, Side.SELL, 100, false, 5));

            assertThrows(
                    IllegalStateException.class,
                    () -> book.restore(List.of(new Order(2, 20, 2, Side.SELL, 100, false, 5))));
        }
    }
}
