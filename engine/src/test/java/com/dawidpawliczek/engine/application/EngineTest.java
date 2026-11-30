package com.dawidpawliczek.engine.application;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.dawidpawliczek.contracts.Asset;
import com.dawidpawliczek.contracts.Side;
import com.dawidpawliczek.engine.fact.Accepted;
import com.dawidpawliczek.engine.fact.BalanceChanged;
import com.dawidpawliczek.engine.fact.CancelFailed;
import com.dawidpawliczek.engine.fact.Cancelled;
import com.dawidpawliczek.engine.fact.DepositFailed;
import com.dawidpawliczek.engine.fact.Deposited;
import com.dawidpawliczek.engine.fact.Expired;
import com.dawidpawliczek.engine.fact.Matched;
import com.dawidpawliczek.engine.fact.RejectReason;
import com.dawidpawliczek.engine.fact.Rejected;
import com.dawidpawliczek.engine.fact.Rested;
import com.dawidpawliczek.engine.wire.CancelRecord;
import com.dawidpawliczek.engine.wire.DepositRecord;
import com.dawidpawliczek.engine.wire.PlaceRecord;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class EngineTest {

    private static final long SEED = 1_000_000;

    private final Engine engine = new Engine();

    private void seed(long... userIds) {
        for (long userId : userIds) {
            engine.apply(deposit(userId, 1, Asset.QUOTE, SEED));
            engine.apply(deposit(userId, 2, Asset.BASE, SEED));
        }
    }

    private static PlaceRecord place(
            long userId, long clientOrderId, Side side, long price, boolean market, long quantity) {
        return new PlaceRecord(userId, clientOrderId, side, price, market, quantity, 0, 0);
    }

    private static PlaceRecord buy(long userId, long clientOrderId, long price, long quantity) {
        return place(userId, clientOrderId, Side.BUY, price, false, quantity);
    }

    private static PlaceRecord sell(long userId, long clientOrderId, long price, long quantity) {
        return place(userId, clientOrderId, Side.SELL, price, false, quantity);
    }

    private static PlaceRecord market(long userId, long clientOrderId, Side side, long quantity) {
        return place(userId, clientOrderId, side, 0, true, quantity);
    }

    private static CancelRecord cancel(long userId, long clientOrderId) {
        return new CancelRecord(clientOrderId, userId, 0, 0);
    }

    private static DepositRecord deposit(long userId, long clientDepositId, Asset asset, long quantity) {
        return new DepositRecord(userId, clientDepositId, asset, quantity, 0, 0);
    }

    @Nested
    class Deposits {

        @Test
        void creditReportsTheNewBalance() {
            assertEquals(
                    List.of(new Deposited(7, 501, Asset.QUOTE, 100), new BalanceChanged(7, Asset.QUOTE, 100, 0)),
                    engine.apply(deposit(7, 501, Asset.QUOTE, 100)));
            assertEquals(
                    List.of(new Deposited(7, 502, Asset.QUOTE, 50), new BalanceChanged(7, Asset.QUOTE, 150, 0)),
                    engine.apply(deposit(7, 502, Asset.QUOTE, 50)));
        }

        @Test
        void zeroOrNegativeQuantityFails() {
            assertEquals(
                    List.of(new DepositFailed(7, 503, Asset.BASE, 0)), engine.apply(deposit(7, 503, Asset.BASE, 0)));
            assertEquals(
                    List.of(new DepositFailed(7, 504, Asset.BASE, -1)), engine.apply(deposit(7, 504, Asset.BASE, -1)));
        }
    }

    @Nested
    class Rejections {

        @Test
        void invalidOrdersAreRejectedAsInvalidNotNsf() {
            seed(7);

            var invalid = List.of(
                    place(7, 1, Side.BUY, 100, false, 0),
                    place(7, 2, Side.SELL, 100, false, -3),
                    place(7, 3, Side.BUY, 0, false, 5),
                    place(7, 4, Side.BUY, Long.MAX_VALUE / 2, false, 3),
                    place(7, 5, Side.SELL, 0, true, 0));

            assertEquals(
                    List.of(
                            new Rejected(7, 1, RejectReason.INVALID_ORDER),
                            new Rejected(7, 2, RejectReason.INVALID_ORDER),
                            new Rejected(7, 3, RejectReason.INVALID_ORDER),
                            new Rejected(7, 4, RejectReason.INVALID_ORDER),
                            new Rejected(7, 5, RejectReason.INVALID_ORDER)),
                    invalid.stream().flatMap(r -> engine.apply(r).stream()).toList());
        }

        @Test
        void invalidIsCheckedBeforeDuplicate() {
            seed(9);
            engine.apply(buy(9, 1, 100, 5));

            assertEquals(List.of(new Rejected(9, 1, RejectReason.INVALID_ORDER)), engine.apply(buy(9, 1, 100, 0)));
        }

        @Test
        void nsfAndFailedCancelsReportNoBalance() {
            assertEquals(List.of(new Rejected(5, 77, RejectReason.NSF)), engine.apply(buy(5, 77, 100, 5)));
            assertEquals(List.of(new CancelFailed(5, 77)), engine.apply(cancel(5, 77)));
        }

        @Test
        void rejectedPlacesDoNotConsumeOrderIds() {
            seed(9);
            engine.apply(buy(9, 1, 100, 0));
            engine.apply(buy(5, 1, 100, 5));

            assertEquals(
                    List.of(
                            new Accepted(0, 9, 1, Side.BUY, 100, false, 5),
                            new Rested(0, 9, 1, Side.BUY, 100, 5),
                            new BalanceChanged(9, Asset.QUOTE, SEED - 500, 500)),
                    engine.apply(buy(9, 1, 100, 5)));

            engine.apply(buy(9, 1, 100, 5));

            assertEquals(
                    List.of(
                            new Accepted(1, 9, 2, Side.BUY, 100, false, 5),
                            new Rested(1, 9, 2, Side.BUY, 100, 5),
                            new BalanceChanged(9, Asset.QUOTE, SEED - 1000, 1000)),
                    engine.apply(buy(9, 2, 100, 5)));
        }
    }

    @Nested
    class ClientOrderIds {

        @Test
        void duplicateOpenIdIsRejectedWithoutReserving() {
            seed(7, 9);
            engine.apply(buy(9, 1, 100, 5));

            assertEquals(
                    List.of(new Rejected(9, 1, RejectReason.DUPLICATE_CLIENT_ORDER_ID)),
                    engine.apply(buy(9, 1, 100, 5)));
            assertEquals(
                    List.of(
                            new Accepted(1, 7, 1, Side.SELL, 100, false, 10),
                            new Matched(0, 9, 1, 1, 7, 1, Side.SELL, 100, 5),
                            new Rested(1, 7, 1, Side.SELL, 100, 5),
                            new BalanceChanged(7, Asset.BASE, SEED - 10, 5),
                            new BalanceChanged(9, Asset.BASE, SEED + 5, 0),
                            new BalanceChanged(9, Asset.QUOTE, SEED - 500, 0),
                            new BalanceChanged(7, Asset.QUOTE, SEED + 500, 0)),
                    engine.apply(sell(7, 1, 100, 10)));
        }

        @Test
        void sameIdFromAnotherUserIsAccepted() {
            seed(7, 9);
            engine.apply(buy(7, 1, 100, 5));

            assertEquals(
                    List.of(
                            new Accepted(1, 9, 1, Side.BUY, 100, false, 5),
                            new Rested(1, 9, 1, Side.BUY, 100, 5),
                            new BalanceChanged(9, Asset.QUOTE, SEED - 500, 500)),
                    engine.apply(buy(9, 1, 100, 5)));
        }

        @Test
        void idIsReusableOnceTheOrderIsNoLongerOpen() {
            seed(7, 9);
            engine.apply(sell(7, 1, 100, 5));
            engine.apply(buy(9, 1, 100, 5));
            engine.apply(sell(7, 1, 100, 5));
            engine.apply(cancel(7, 1));

            assertEquals(
                    List.of(
                            new Accepted(3, 7, 1, Side.SELL, 100, false, 5),
                            new Rested(3, 7, 1, Side.SELL, 100, 5),
                            new BalanceChanged(7, Asset.BASE, SEED - 10, 5)),
                    engine.apply(sell(7, 1, 100, 5)));
        }
    }

    @Nested
    class LimitOrders {

        @Test
        void takerBuyIsAcceptedMatchedAndSettled() {
            seed(7, 9);
            engine.apply(sell(7, 1, 100, 5));

            assertEquals(
                    List.of(
                            new Accepted(1, 9, 1, Side.BUY, 100, false, 5),
                            new Matched(0, 7, 1, 1, 9, 1, Side.BUY, 100, 5),
                            new BalanceChanged(9, Asset.QUOTE, SEED - 500, 0),
                            new BalanceChanged(9, Asset.BASE, SEED + 5, 0),
                            new BalanceChanged(7, Asset.QUOTE, SEED + 500, 0),
                            new BalanceChanged(7, Asset.BASE, SEED - 5, 0)),
                    engine.apply(buy(9, 1, 100, 5)));
        }

        @Test
        void priceImprovementRefundsTheTakerBuyer() {
            seed(7, 9);
            engine.apply(sell(7, 1, 100, 5));

            assertEquals(
                    List.of(
                            new Accepted(1, 9, 1, Side.BUY, 105, false, 5),
                            new Matched(0, 7, 1, 1, 9, 1, Side.BUY, 100, 5),
                            new BalanceChanged(9, Asset.QUOTE, SEED - 500, 0),
                            new BalanceChanged(9, Asset.BASE, SEED + 5, 0),
                            new BalanceChanged(7, Asset.QUOTE, SEED + 500, 0),
                            new BalanceChanged(7, Asset.BASE, SEED - 5, 0)),
                    engine.apply(buy(9, 1, 105, 5)));
        }

        @Test
        void partialFillRestsTheRemainderAfterItsMatches() {
            seed(7, 9);
            engine.apply(sell(7, 1, 100, 5));

            assertEquals(
                    List.of(
                            new Accepted(1, 9, 1, Side.BUY, 100, false, 8),
                            new Matched(0, 7, 1, 1, 9, 1, Side.BUY, 100, 5),
                            new Rested(1, 9, 1, Side.BUY, 100, 3),
                            new BalanceChanged(9, Asset.QUOTE, SEED - 800, 300),
                            new BalanceChanged(9, Asset.BASE, SEED + 5, 0),
                            new BalanceChanged(7, Asset.QUOTE, SEED + 500, 0),
                            new BalanceChanged(7, Asset.BASE, SEED - 5, 0)),
                    engine.apply(buy(9, 1, 100, 8)));
        }

        @Test
        void restingOrderReportsTheReservedBalance() {
            seed(9);

            assertEquals(
                    List.of(
                            new Accepted(0, 9, 1, Side.BUY, 100, false, 5),
                            new Rested(0, 9, 1, Side.BUY, 100, 5),
                            new BalanceChanged(9, Asset.QUOTE, SEED - 500, 500)),
                    engine.apply(buy(9, 1, 100, 5)));
        }

        @Test
        void selfTradeReportsBothBalancesOfOneUser() {
            seed(7);
            engine.apply(sell(7, 1, 100, 5));

            assertEquals(
                    List.of(
                            new Accepted(1, 7, 2, Side.BUY, 100, false, 5),
                            new Matched(0, 7, 1, 1, 7, 2, Side.BUY, 100, 5),
                            new BalanceChanged(7, Asset.QUOTE, SEED, 0),
                            new BalanceChanged(7, Asset.BASE, SEED, 0)),
                    engine.apply(buy(7, 2, 100, 5)));
        }
    }

    @Nested
    class MarketOrders {

        @Test
        void sellMatchesThenExpiresAndReleasesTheRemainder() {
            seed(7, 9);
            engine.apply(buy(9, 1, 100, 5));

            assertEquals(
                    List.of(
                            new Accepted(1, 7, 1, Side.SELL, 0, true, 8),
                            new Matched(0, 9, 1, 1, 7, 1, Side.SELL, 100, 5),
                            new Expired(1, 7, 1, Side.SELL, 3),
                            new BalanceChanged(7, Asset.BASE, SEED - 5, 0),
                            new BalanceChanged(9, Asset.BASE, SEED + 5, 0),
                            new BalanceChanged(9, Asset.QUOTE, SEED - 500, 0),
                            new BalanceChanged(7, Asset.QUOTE, SEED + 500, 0)),
                    engine.apply(market(7, 1, Side.SELL, 8)));
        }

        @Test
        void buyReservesExactBookCost() {
            seed(7, 8, 9);
            engine.apply(sell(7, 1, 100, 5));
            engine.apply(sell(8, 1, 101, 5));

            assertEquals(
                    List.of(
                            new Accepted(2, 9, 1, Side.BUY, 0, true, 8),
                            new Matched(0, 7, 1, 2, 9, 1, Side.BUY, 100, 5),
                            new Matched(1, 8, 1, 2, 9, 1, Side.BUY, 101, 3),
                            new BalanceChanged(9, Asset.QUOTE, SEED - 803, 0),
                            new BalanceChanged(9, Asset.BASE, SEED + 8, 0),
                            new BalanceChanged(7, Asset.QUOTE, SEED + 500, 0),
                            new BalanceChanged(7, Asset.BASE, SEED - 5, 0),
                            new BalanceChanged(8, Asset.QUOTE, SEED + 303, 0),
                            new BalanceChanged(8, Asset.BASE, SEED - 5, 2)),
                    engine.apply(market(9, 1, Side.BUY, 8)));
        }

        @Test
        void buyIntoEmptyAsksByAWalletlessUserExpiresWhole() {
            assertEquals(
                    List.of(new Accepted(0, 5, 1, Side.BUY, 0, true, 8), new Expired(0, 5, 1, Side.BUY, 8)),
                    engine.apply(market(5, 1, Side.BUY, 8)));
        }
    }

    @Nested
    class Cancels {

        @Test
        void releaseTheReservationAndRemoveTheOrder() {
            seed(7, 9);
            engine.apply(buy(9, 1, 100, 5));

            assertEquals(
                    List.of(new Cancelled(0, 9, 1, Side.BUY, 100, 5), new BalanceChanged(9, Asset.QUOTE, SEED, 0)),
                    engine.apply(cancel(9, 1)));
            assertEquals(
                    List.of(
                            new Accepted(1, 7, 1, Side.SELL, 100, false, 5),
                            new Rested(1, 7, 1, Side.SELL, 100, 5),
                            new BalanceChanged(7, Asset.BASE, SEED - 5, 5)),
                    engine.apply(sell(7, 1, 100, 5)));
        }

        @Test
        void afterAPartialFillReleaseExactlyTheRemainder() {
            seed(7, 9);

            assertEquals(
                    List.of(
                            new Accepted(0, 9, 1, Side.BUY, 100, false, 10),
                            new Rested(0, 9, 1, Side.BUY, 100, 10),
                            new BalanceChanged(9, Asset.QUOTE, SEED - 1000, 1000)),
                    engine.apply(buy(9, 1, 100, 10)));
            assertEquals(
                    List.of(
                            new Accepted(1, 7, 1, Side.SELL, 100, false, 6),
                            new Matched(0, 9, 1, 1, 7, 1, Side.SELL, 100, 6),
                            new BalanceChanged(7, Asset.BASE, SEED - 6, 0),
                            new BalanceChanged(9, Asset.BASE, SEED + 6, 0),
                            new BalanceChanged(9, Asset.QUOTE, SEED - 1000, 400),
                            new BalanceChanged(7, Asset.QUOTE, SEED + 600, 0)),
                    engine.apply(sell(7, 1, 100, 6)));
            assertEquals(
                    List.of(
                            new Cancelled(0, 9, 1, Side.BUY, 100, 4),
                            new BalanceChanged(9, Asset.QUOTE, SEED - 600, 0)),
                    engine.apply(cancel(9, 1)));
        }

        @Test
        void ofUnknownClientOrderIdFail() {
            seed(7, 9);
            engine.apply(sell(7, 1, 100, 5));

            assertEquals(List.of(new CancelFailed(9, 1)), engine.apply(cancel(9, 1)));
        }
    }
}
