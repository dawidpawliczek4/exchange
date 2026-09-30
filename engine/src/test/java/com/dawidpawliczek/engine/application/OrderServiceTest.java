package com.dawidpawliczek.engine.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dawidpawliczek.contracts.Asset;
import com.dawidpawliczek.contracts.Side;
import com.dawidpawliczek.contracts.command.CancelOrderCommand;
import com.dawidpawliczek.contracts.command.DepositCommand;
import com.dawidpawliczek.contracts.command.OrderCommand;
import com.dawidpawliczek.contracts.command.PlaceOrderCommand;
import com.dawidpawliczek.engine.fact.Accepted;
import com.dawidpawliczek.engine.fact.BalanceChanged;
import com.dawidpawliczek.engine.fact.CancelFailed;
import com.dawidpawliczek.engine.fact.Cancelled;
import com.dawidpawliczek.engine.fact.DepositFailed;
import com.dawidpawliczek.engine.fact.Deposited;
import com.dawidpawliczek.engine.fact.Expired;
import com.dawidpawliczek.engine.fact.Fact;
import com.dawidpawliczek.engine.fact.Matched;
import com.dawidpawliczek.engine.fact.RejectReason;
import com.dawidpawliczek.engine.fact.Rejected;
import com.dawidpawliczek.engine.fact.Rested;
import com.dawidpawliczek.engine.ports.EngineOutput;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class OrderServiceTest {

    private static final EngineOutput NO_OP_OUTPUT = (timestamp, facts) -> {};
    private static final long SEED = 1_000_000;
    private static final AtomicLong CLIENT_ORDER_IDS = new AtomicLong(1_000);

    private record Emitted(long timestamp, List<Fact> facts) {}

    private static final class RecordingOutput implements EngineOutput {
        private final List<Emitted> emitted = new ArrayList<>();

        @Override
        public void emit(long timestamp, List<Fact> facts) {
            emitted.add(new Emitted(timestamp, List.copyOf(facts)));
        }

        List<Emitted> drainEmitted() {
            var out = List.copyOf(emitted);
            emitted.clear();
            return out;
        }

        List<Fact> drainAll() {
            return drainEmitted().stream().flatMap(e -> e.facts().stream()).toList();
        }

        List<Fact> drain() {
            return drainAll().stream()
                    .filter(fact -> !(fact instanceof BalanceChanged))
                    .toList();
        }
    }

    private static void submit(OrderService service, OrderCommand cmd, long offset) throws InterruptedException {
        service.submit(cmd, offset).join();
    }

    private static long seed(OrderService service, long offset, long... userIds) throws InterruptedException {
        for (long userId : userIds) {
            submit(service, new DepositCommand(userId, Asset.QUOTE, SEED), offset++);
            submit(service, new DepositCommand(userId, Asset.BASE, SEED), offset++);
        }
        return offset;
    }

    private static <T extends Fact> List<T> only(Class<T> type, List<Fact> facts) {
        return facts.stream().filter(type::isInstance).map(type::cast).toList();
    }

    private record Match(
            long makerOrderId,
            long makerUserId,
            long takerOrderId,
            long takerUserId,
            Side takerSide,
            long price,
            long quantity) {}

    private static List<Match> matches(List<Fact> facts) {
        return only(Matched.class, facts).stream()
                .map(m -> new Match(
                        m.makerOrderId(),
                        m.makerUserId(),
                        m.takerOrderId(),
                        m.takerUserId(),
                        m.takerSide(),
                        m.price(),
                        m.quantity()))
                .toList();
    }

    private static PlaceOrderCommand sell(long userId, long price, long quantity) {
        return sell(userId, price, quantity, CLIENT_ORDER_IDS.getAndIncrement());
    }

    private static PlaceOrderCommand sell(long userId, long price, long quantity, long clientOrderId) {
        return new PlaceOrderCommand(userId, clientOrderId, Side.SELL, price, false, quantity);
    }

    private static PlaceOrderCommand buy(long userId, long price, long quantity) {
        return buy(userId, price, quantity, CLIENT_ORDER_IDS.getAndIncrement());
    }

    private static PlaceOrderCommand buy(long userId, long price, long quantity, long clientOrderId) {
        return new PlaceOrderCommand(userId, clientOrderId, Side.BUY, price, false, quantity);
    }

    private static PlaceOrderCommand market(long userId, Side side, long quantity) {
        return new PlaceOrderCommand(userId, CLIENT_ORDER_IDS.getAndIncrement(), side, 0, true, quantity);
    }

    private static List<List<Match>> probeSequence(OrderService service, RecordingOutput output)
            throws InterruptedException {
        var probes = new ArrayList<List<Match>>();
        submit(service, buy(6, 99, 3), 21);
        probes.add(matches(output.drain()));
        submit(service, buy(7, 101, 4), 22);
        probes.add(matches(output.drain()));
        submit(service, sell(8, 100, 2), 23);
        probes.add(matches(output.drain()));
        return probes;
    }

    @Test
    void cancelRemovesRestingOrderSoLaterOrderDoesNotTrade() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 7, 9);

        submit(service, sell(7, 100, 5, 1), 10);
        assertTrue(matches(output.drain()).isEmpty());

        submit(service, new CancelOrderCommand(7, 1), 11);
        assertEquals(List.of(new Cancelled(0, 7, 1, Side.SELL, 100, 5)), output.drain());

        submit(service, buy(9, 100, 5), 12);
        assertTrue(matches(output.drain()).isEmpty());
        service.close();
    }

    @Test
    void tradeSettlesBothSides() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 7, 9);

        submit(service, sell(7, 100, 5), 10);
        submit(service, buy(9, 100, 5), 11);
        assertEquals(List.of(new Match(0, 7, 1, 9, Side.BUY, 100, 5)), matches(output.drain()));

        assertEquals(SEED + 500, service.ledger().cashOf(7));
        assertEquals(SEED - 5, service.ledger().assetOf(7));
        assertEquals(SEED - 500, service.ledger().cashOf(9));
        assertEquals(SEED + 5, service.ledger().assetOf(9));
        service.close();
    }

    @Test
    void acceptedPrecedesItsMatchesAndKeepsTheOriginalQuantity() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 7, 9);
        submit(service, sell(7, 100, 5, 4), 10);
        output.drain();

        submit(service, buy(9, 100, 5, 1), 11);

        assertEquals(
                List.of(
                        new Accepted(1, 9, 1, Side.BUY, 100, false, 5),
                        new Matched(0, 7, 4, 1, 9, 1, Side.BUY, 100, 5)),
                output.drain());
        service.close();
    }

    @Test
    void partialFillRestsTheRemainderAfterItsMatches() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 7, 9);
        submit(service, sell(7, 100, 5, 4), 10);
        output.drain();

        submit(service, buy(9, 100, 8, 1), 11);

        assertEquals(
                List.of(
                        new Accepted(1, 9, 1, Side.BUY, 100, false, 8),
                        new Matched(0, 7, 4, 1, 9, 1, Side.BUY, 100, 5),
                        new Rested(1, 9, 1, Side.BUY, 100, 3)),
                output.drain());
        assertEquals(SEED - 800, service.ledger().cashOf(9));
        service.close();
    }

    @Test
    void priceImprovementRefundsTakerBuyer() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 7, 9);

        submit(service, sell(7, 100, 5), 10);
        submit(service, buy(9, 105, 5), 11);
        assertEquals(List.of(new Match(0, 7, 1, 9, Side.BUY, 100, 5)), matches(output.drain()));

        assertEquals(SEED - 500, service.ledger().cashOf(9));
        assertEquals(SEED + 5, service.ledger().assetOf(9));
        service.close();
    }

    @Test
    void nsfPlaceIsRejectedAndLedgerUntouched() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);

        submit(service, buy(5, 100, 5, 77), 0);

        assertEquals(List.of(new Rejected(5, 77, RejectReason.NSF)), output.drain());
        assertEquals(0, service.ledger().cashOf(5));
        service.close();
    }

    @Test
    void cancelReleasesReservation() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 9);

        submit(service, buy(9, 100, 5, 1), 10);
        assertEquals(SEED - 500, service.ledger().cashOf(9));
        output.drain();

        submit(service, new CancelOrderCommand(9, 1), 11);
        assertEquals(List.of(new Cancelled(0, 9, 1, Side.BUY, 100, 5)), output.drain());
        assertEquals(SEED, service.ledger().cashOf(9));
        service.close();
    }

    @Test
    void partialFillThenCancelReleasesExactlyTheRemainder() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 7, 9);

        submit(service, buy(9, 100, 10, 1), 10);
        assertEquals(SEED - 1000, service.ledger().cashOf(9));

        submit(service, sell(7, 100, 6), 11);
        assertEquals(List.of(new Match(0, 9, 1, 7, Side.SELL, 100, 6)), matches(output.drain()));

        submit(service, new CancelOrderCommand(9, 1), 12);
        assertEquals(List.of(new Cancelled(0, 9, 1, Side.BUY, 100, 4)), output.drain());
        assertEquals(SEED - 600, service.ledger().cashOf(9));
        assertEquals(SEED + 6, service.ledger().assetOf(9));
        service.close();
    }

    @Test
    void marketSellReleasesUnfilledRemainder() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 7, 9);

        submit(service, buy(9, 100, 5), 10);
        submit(service, market(7, Side.SELL, 8), 11);
        assertEquals(List.of(new Match(0, 9, 1, 7, Side.SELL, 100, 5)), matches(output.drain()));

        assertEquals(SEED - 5, service.ledger().assetOf(7));
        assertEquals(SEED + 500, service.ledger().cashOf(7));
        service.close();
    }

    @Test
    void marketBuyReservesExactBookCost() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 7, 8, 9);

        submit(service, sell(7, 100, 5), 10);
        submit(service, sell(8, 101, 5), 11);
        submit(service, market(9, Side.BUY, 8), 12);
        assertEquals(
                List.of(new Match(0, 7, 2, 9, Side.BUY, 100, 5), new Match(1, 8, 2, 9, Side.BUY, 101, 3)),
                matches(output.drain()));

        assertEquals(SEED - 803, service.ledger().cashOf(9));
        assertEquals(SEED + 8, service.ledger().assetOf(9));
        service.close();
    }

    @Test
    void acceptedPlaceCarriesEngineOrderId() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 7);
        output.drain();

        submit(service, sell(7, 100, 5, 1), 10);
        submit(service, sell(7, 100, 5, 2), 11);

        assertEquals(
                List.of(
                        new Accepted(0, 7, 1, Side.SELL, 100, false, 5),
                        new Accepted(1, 7, 2, Side.SELL, 100, false, 5)),
                only(Accepted.class, output.drain()));
        service.close();
    }

    @Test
    void marketOrderIsAccepted() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 7, 9);
        submit(service, buy(9, 100, 5), 10);
        output.drain();

        submit(service, market(7, Side.SELL, 5), 11);

        var accepted = assertInstanceOf(Accepted.class, output.drain().getFirst());
        assertEquals(7, accepted.userId());
        assertEquals(1, accepted.orderId());
        assertTrue(accepted.market());
        service.close();
    }

    @Test
    void invalidOrdersAreRejectedAsInvalidNotNsf() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 7);
        output.drain();

        submit(service, new PlaceOrderCommand(7, 1, Side.BUY, 100, false, 0), 10);
        submit(service, new PlaceOrderCommand(7, 2, Side.SELL, 100, false, -3), 11);
        submit(service, new PlaceOrderCommand(7, 3, Side.BUY, 0, false, 5), 12);
        submit(service, new PlaceOrderCommand(7, 4, Side.BUY, Long.MAX_VALUE / 2, false, 3), 13);
        submit(service, new PlaceOrderCommand(7, 5, Side.SELL, 0, true, 0), 14);

        assertEquals(
                List.of(
                        new Rejected(7, 1, RejectReason.INVALID_ORDER),
                        new Rejected(7, 2, RejectReason.INVALID_ORDER),
                        new Rejected(7, 3, RejectReason.INVALID_ORDER),
                        new Rejected(7, 4, RejectReason.INVALID_ORDER),
                        new Rejected(7, 5, RejectReason.INVALID_ORDER)),
                output.drainAll());
        assertEquals(SEED, service.ledger().cashOf(7));
        assertEquals(SEED, service.ledger().assetOf(7));
        service.close();
    }

    @Test
    void invalidIsCheckedBeforeDuplicate() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 9);
        submit(service, buy(9, 100, 5, 1), 10);
        output.drain();

        submit(service, buy(9, 100, 0, 1), 11);

        assertEquals(List.of(new Rejected(9, 1, RejectReason.INVALID_ORDER)), output.drainAll());
        service.close();
    }

    @Test
    void marketBuyIntoEmptyAsksByAWalletlessUserIsAcceptedAndExpiresWhole() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);

        submit(service, new PlaceOrderCommand(5, 1, Side.BUY, 0, true, 8), 0);

        assertEquals(
                List.of(new Accepted(0, 5, 1, Side.BUY, 0, true, 8), new Expired(0, 5, 1, Side.BUY, 8)),
                output.drainAll());
        service.close();
    }

    @Test
    void depositIsFollowedByTheNewBalance() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);

        submit(service, new DepositCommand(7, Asset.QUOTE, 100), 0);
        submit(service, new DepositCommand(7, Asset.QUOTE, 50), 1);
        submit(service, new DepositCommand(7, Asset.BASE, 0), 2);

        assertEquals(
                List.of(
                        new Deposited(7, Asset.QUOTE, 100),
                        new BalanceChanged(7, Asset.QUOTE, 100),
                        new Deposited(7, Asset.QUOTE, 50),
                        new BalanceChanged(7, Asset.QUOTE, 150),
                        new DepositFailed(7, Asset.BASE, 0)),
                output.drainAll());
        service.close();
    }

    @Test
    void restingLimitReportsTheReservedBalance() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 9);
        output.drain();

        submit(service, buy(9, 100, 5, 1), 10);

        assertEquals(
                List.of(
                        new Accepted(0, 9, 1, Side.BUY, 100, false, 5),
                        new Rested(0, 9, 1, Side.BUY, 100, 5),
                        new BalanceChanged(9, Asset.QUOTE, SEED - 500)),
                output.drainAll());
        service.close();
    }

    @Test
    void tradeReportsEachTouchedBalanceOnceAfterAllOtherFacts() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 7, 9);
        submit(service, sell(7, 100, 5), 10);
        output.drain();

        submit(service, buy(9, 105, 5), 11);

        var facts = output.drainAll();
        assertEquals(
                List.of(
                        new BalanceChanged(9, Asset.QUOTE, SEED - 500),
                        new BalanceChanged(9, Asset.BASE, SEED + 5),
                        new BalanceChanged(7, Asset.QUOTE, SEED + 500)),
                facts.subList(facts.size() - 3, facts.size()));
        assertEquals(3, only(BalanceChanged.class, facts).size());
        service.close();
    }

    @Test
    void marketSellRemainderExpiresAndIsReleased() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 7, 9);
        submit(service, buy(9, 100, 5), 10);
        output.drain();

        submit(service, new PlaceOrderCommand(7, 55, Side.SELL, 0, true, 8), 11);

        var facts = output.drainAll();
        assertEquals(List.of(new Expired(1, 7, 55, Side.SELL, 3)), only(Expired.class, facts));
        assertEquals(
                List.of(
                        new BalanceChanged(7, Asset.BASE, SEED - 5),
                        new BalanceChanged(9, Asset.BASE, SEED + 5),
                        new BalanceChanged(7, Asset.QUOTE, SEED + 500)),
                only(BalanceChanged.class, facts));
        service.close();
    }

    @Test
    void cancelReportsTheReleasedBalance() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 9);
        submit(service, buy(9, 100, 5, 1), 10);
        output.drain();

        submit(service, new CancelOrderCommand(9, 1), 11);

        assertEquals(
                List.of(new Cancelled(0, 9, 1, Side.BUY, 100, 5), new BalanceChanged(9, Asset.QUOTE, SEED)),
                output.drainAll());
        service.close();
    }

    @Test
    void selfTradeReportsBothBalancesOfOneUser() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 7);
        submit(service, sell(7, 100, 5), 10);
        output.drain();

        submit(service, buy(7, 100, 5), 11);

        assertEquals(
                List.of(new BalanceChanged(7, Asset.QUOTE, SEED), new BalanceChanged(7, Asset.BASE, SEED)),
                only(BalanceChanged.class, output.drainAll()));
        service.close();
    }

    @Test
    void rejectionsAndFailedCancelsReportNoBalance() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);

        submit(service, buy(5, 100, 5, 77), 0);
        submit(service, new CancelOrderCommand(5, 77), 1);

        assertEquals(List.of(new Rejected(5, 77, RejectReason.NSF), new CancelFailed(5, 77)), output.drainAll());
        service.close();
    }

    @Test
    void duplicateOpenClientOrderIdIsRejectedWithoutReserving() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 7, 9);
        submit(service, buy(9, 100, 5, 1), 10);
        output.drain();

        submit(service, buy(9, 100, 5, 1), 11);

        assertEquals(List.of(new Rejected(9, 1, RejectReason.DUPLICATE_CLIENT_ORDER_ID)), output.drain());
        assertEquals(SEED - 500, service.ledger().cashOf(9));

        submit(service, sell(7, 100, 10), 12);
        assertEquals(List.of(new Match(0, 9, 2, 7, Side.SELL, 100, 5)), matches(output.drain()));
        service.close();
    }

    @Test
    void sameClientOrderIdFromAnotherUserIsAccepted() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 7, 9);
        output.drain();

        submit(service, buy(7, 100, 5, 1), 10);
        submit(service, buy(9, 100, 5, 1), 11);

        var facts = output.drain();
        assertEquals(2, only(Accepted.class, facts).size());
        assertTrue(only(Rejected.class, facts).isEmpty());
        service.close();
    }

    @Test
    void clientOrderIdIsReusableOnceTheOrderIsNoLongerOpen() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 7, 9);

        submit(service, sell(7, 100, 5, 1), 10);
        submit(service, buy(9, 100, 5), 11);
        submit(service, sell(7, 100, 5, 1), 12);
        submit(service, new CancelOrderCommand(7, 1), 13);
        output.drain();

        submit(service, sell(7, 100, 5, 1), 14);

        assertEquals(
                List.of(new Accepted(3, 7, 1, Side.SELL, 100, false, 5), new Rested(3, 7, 1, Side.SELL, 100, 5)),
                output.drain());
        service.close();
    }

    @Test
    void cancelOfUnknownClientOrderIdFails() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 7, 9);
        submit(service, sell(7, 100, 5, 1), 10);
        output.drain();

        submit(service, new CancelOrderCommand(9, 1), 11);

        assertEquals(List.of(new CancelFailed(9, 1)), output.drain());
        assertEquals(SEED - 5, service.ledger().assetOf(7));
        service.close();
    }

    @Test
    void depositsSucceedOrFailWithTheirQuantity() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);

        submit(service, new DepositCommand(42, Asset.BASE, 7), 0);
        submit(service, new DepositCommand(42, Asset.QUOTE, -1), 1);

        assertEquals(List.of(new Deposited(42, Asset.BASE, 7), new DepositFailed(42, Asset.QUOTE, -1)), output.drain());
        service.close();
    }

    @Nested
    class Batched {

        private static Job job(OrderCommand cmd, long offset) {
            return new Job(cmd, offset, new CompletableFuture<>());
        }

        @Test
        void cancelBeforePlaceInOneBatchCompletesBothFutures() throws InterruptedException {
            var log = new RecordingCommandLog();
            var output = new RecordingOutput();
            var service = new OrderService(log, output);
            seed(service, 0, 7);
            output.drain();

            var cancelJob = job(new CancelOrderCommand(9, 999), 10);
            var placeJob = job(sell(7, 100, 5), 11);
            service.processBatch(List.of(cancelJob, placeJob));

            assertTrue(cancelJob.result().isDone());
            assertTrue(placeJob.result().isDone());
            var emitted = output.drainEmitted();
            assertEquals(2, emitted.size());
            assertEquals(List.of(new CancelFailed(9, 999)), emitted.getFirst().facts());
            assertInstanceOf(Accepted.class, emitted.getLast().facts().getFirst());
            assertEquals(4, log.size());
            assertEquals(11, service.lastSourceOffset());
            service.close();
        }

        @Test
        void placeCancelPlaceInOneBatchLeavesNothingToTrade() throws InterruptedException {
            var output = new RecordingOutput();
            var service = new OrderService(new RecordingCommandLog(), output);
            seed(service, 0, 7, 9);
            output.drain();

            var sellJob = job(sell(7, 100, 5, 1), 10);
            var cancelJob = job(new CancelOrderCommand(7, 1), 11);
            var buyJob = job(buy(9, 100, 5), 12);
            service.processBatch(List.of(sellJob, cancelJob, buyJob));

            var facts = output.drain();
            assertEquals(List.of(new Cancelled(0, 7, 1, Side.SELL, 100, 5)), only(Cancelled.class, facts));
            assertTrue(matches(facts).isEmpty());
            assertEquals(12, service.lastSourceOffset());
            service.close();
        }

        @Test
        void depositBeforeCrossingPlacesInOneBatchStillTrades() throws InterruptedException {
            var output = new RecordingOutput();
            var service = new OrderService(new RecordingCommandLog(), output);
            seed(service, 0, 7, 9);
            output.drain();

            var depositJob = job(new DepositCommand(42, Asset.QUOTE, 1000), 10);
            var sellJob = job(sell(7, 100, 5), 11);
            var buyJob = job(buy(9, 100, 5), 12);
            service.processBatch(List.of(depositJob, sellJob, buyJob));

            var facts = output.drain();
            assertEquals(
                    List.of(Deposited.class, Accepted.class, Rested.class, Accepted.class, Matched.class),
                    facts.stream().map(Object::getClass).toList());
            assertEquals(List.of(new Match(0, 7, 1, 9, Side.BUY, 100, 5)), matches(facts));
            assertEquals(12, service.lastSourceOffset());
            service.close();
        }

        @Test
        void nsfInsideBatchDoesNotDisturbLaterCommands() throws InterruptedException {
            var output = new RecordingOutput();
            var service = new OrderService(new RecordingCommandLog(), output);
            seed(service, 0, 7, 9);
            output.drain();

            var brokeJob = job(buy(55, 100, 5), 10);
            var sellJob = job(sell(7, 100, 5), 11);
            var buyJob = job(buy(9, 100, 5), 12);
            service.processBatch(List.of(brokeJob, sellJob, buyJob));

            var facts = output.drain();
            assertEquals(55, assertInstanceOf(Rejected.class, facts.getFirst()).userId());
            assertEquals(List.of(new Match(1, 7, 2, 9, Side.BUY, 100, 5)), matches(facts));
            service.close();
        }

        @Test
        void placesBeforeCancelInOneBatchTradeAndReject() throws InterruptedException {
            var output = new RecordingOutput();
            var service = new OrderService(new RecordingCommandLog(), output);
            seed(service, 0, 7, 9);
            output.drain();

            var sellJob = job(sell(7, 100, 5), 10);
            var buyJob = job(buy(9, 100, 5), 11);
            var cancelJob = job(new CancelOrderCommand(9, 999), 12);
            service.processBatch(List.of(sellJob, buyJob, cancelJob));

            var facts = output.drain();
            assertEquals(List.of(new Match(0, 7, 1, 9, Side.BUY, 100, 5)), matches(facts));
            assertEquals(new CancelFailed(9, 999), facts.getLast());
            assertEquals(12, service.lastSourceOffset());
            service.close();
        }

        @Test
        void duplicateOffsetInsideOneBatchIsDropped() throws InterruptedException {
            var log = new RecordingCommandLog();
            var output = new RecordingOutput();
            var service = new OrderService(log, output);
            seed(service, 0, 7, 9);
            output.drain();

            var sellJob = job(sell(7, 100, 5), 10);
            var duplicateJob = job(sell(7, 100, 5), 10);
            var buyJob = job(buy(9, 100, 5), 11);
            service.processBatch(List.of(sellJob, duplicateJob, buyJob));

            assertTrue(duplicateJob.result().isDone());
            var emitted = output.drainEmitted();
            assertEquals(2, emitted.size());
            assertEquals(
                    List.of(new Match(0, 7, 1, 9, Side.BUY, 100, 5)),
                    matches(emitted.stream().flatMap(e -> e.facts().stream()).toList()));
            assertEquals(6, log.size());
            assertEquals(11, service.lastSourceOffset());
            service.close();
        }
    }

    @Nested
    class Recovery {
        @Test
        void recoveryReappliesCancel() throws InterruptedException {
            var log = new RecordingCommandLog();
            var service1 = new OrderService(log, NO_OP_OUTPUT);
            seed(service1, 0, 7, 9);
            submit(service1, sell(7, 100, 5, 1), 10);
            submit(service1, new CancelOrderCommand(7, 1), 11);
            service1.close();

            var output = new RecordingOutput();
            var service2 = new OrderService(log, output);
            assertEquals(11, service2.lastSourceOffset());
            assertEquals(List.of(new Cancelled(0, 7, 1, Side.SELL, 100, 5)), only(Cancelled.class, output.drain()));

            submit(service2, buy(9, 100, 5), 12);
            assertTrue(matches(output.drain()).isEmpty());
            service2.close();
        }

        @Test
        void recoveryRebuildsOpenClientOrderIds() throws InterruptedException {
            var log = new RecordingCommandLog();
            var service1 = new OrderService(log, NO_OP_OUTPUT);
            seed(service1, 0, 7);
            submit(service1, sell(7, 100, 5, 1), 10);
            service1.close();

            var output = new RecordingOutput();
            var service2 = new OrderService(log, output);
            output.drain();

            submit(service2, sell(7, 100, 5, 1), 11);
            assertEquals(List.of(new Rejected(7, 1, RejectReason.DUPLICATE_CLIENT_ORDER_ID)), output.drain());

            submit(service2, new CancelOrderCommand(7, 1), 12);
            assertEquals(List.of(new Cancelled(0, 7, 1, Side.SELL, 100, 5)), output.drain());
            service2.close();
        }

        @Test
        void recoveryRebuildsBookIdCounterAndWatermark() throws InterruptedException {
            var log = new RecordingCommandLog();
            var service1 = new OrderService(log, NO_OP_OUTPUT);
            seed(service1, 0, 7, 8, 9);
            submit(service1, sell(7, 100, 5), 10);
            submit(service1, sell(8, 101, 5), 11);
            service1.close();

            var output = new RecordingOutput();
            var service2 = new OrderService(log, output);
            assertEquals(11, service2.lastSourceOffset());
            assertTrue(matches(output.drain()).isEmpty());

            submit(service2, buy(9, 101, 10), 12);
            assertEquals(
                    List.of(new Match(0, 7, 2, 9, Side.BUY, 100, 5), new Match(1, 8, 2, 9, Side.BUY, 101, 5)),
                    matches(output.drain()));
            assertEquals(12, service2.lastSourceOffset());
            service2.close();
        }

        @Test
        void recoveryRebuildsBalancesAndReproducesRejections() throws InterruptedException {
            var log = new RecordingCommandLog();
            var service1 = new OrderService(log, NO_OP_OUTPUT);
            seed(service1, 0, 7, 9);
            submit(service1, sell(7, 100, 5), 10);
            submit(service1, buy(9, 100, 5), 11);
            submit(service1, sell(55, 100, 5), 12);
            long cash7 = service1.ledger().cashOf(7);
            long asset7 = service1.ledger().assetOf(7);
            long cash9 = service1.ledger().cashOf(9);
            long asset9 = service1.ledger().assetOf(9);
            service1.close();

            var output = new RecordingOutput();
            var service2 = new OrderService(log, output);
            assertEquals(12, service2.lastSourceOffset());
            var replayed = output.drain();
            assertEquals(List.of(new Match(0, 7, 1, 9, Side.BUY, 100, 5)), matches(replayed));
            assertEquals(
                    55, assertInstanceOf(Rejected.class, replayed.getLast()).userId());
            assertEquals(cash7, service2.ledger().cashOf(7));
            assertEquals(asset7, service2.ledger().assetOf(7));
            assertEquals(cash9, service2.ledger().cashOf(9));
            assertEquals(asset9, service2.ledger().assetOf(9));
            assertEquals(0, service2.ledger().assetOf(55));

            submit(service2, buy(9, 100, 5), 13);
            assertTrue(matches(output.drain()).isEmpty());
            service2.close();
        }

        @Test
        void duplicateOffsetIsDropped() throws InterruptedException {
            var log = new RecordingCommandLog();
            var output = new RecordingOutput();
            var service = new OrderService(log, output);
            seed(service, 0, 7, 9);

            submit(service, sell(7, 100, 5), 10);
            submit(service, sell(7, 100, 5), 10);
            assertTrue(matches(output.drain()).isEmpty());
            assertEquals(5, log.size());

            submit(service, buy(9, 100, 5), 11);
            assertEquals(List.of(new Match(0, 7, 1, 9, Side.BUY, 100, 5)), matches(output.drain()));

            submit(service, buy(9, 100, 1), 12);
            assertTrue(matches(output.drain()).isEmpty());
            service.close();

            var recoveredOutput = new RecordingOutput();
            var recovered = new OrderService(log, recoveredOutput);
            assertEquals(List.of(new Match(0, 7, 1, 9, Side.BUY, 100, 5)), matches(recoveredOutput.drain()));
            submit(recovered, sell(7, 100, 5), 12);
            assertTrue(recoveredOutput.drain().isEmpty());
            assertEquals(7, log.size());
            recovered.close();
        }

        @Test
        void recoveryReappliesDeposit() throws InterruptedException {
            var log = new RecordingCommandLog();
            var service1 = new OrderService(log, NO_OP_OUTPUT);
            submit(service1, new DepositCommand(42, Asset.QUOTE, Long.MAX_VALUE), 0);
            service1.close();

            var output = new RecordingOutput();
            var service2 = new OrderService(log, output);
            assertEquals(0, service2.lastSourceOffset());
            assertEquals(List.of(new Deposited(42, Asset.QUOTE, Long.MAX_VALUE)), output.drain());

            submit(service2, new DepositCommand(42, Asset.QUOTE, 1), 1);
            assertEquals(List.of(new DepositFailed(42, Asset.QUOTE, 1)), output.drain());

            submit(service2, new DepositCommand(42, Asset.QUOTE, 1000), 0);
            assertTrue(output.drain().isEmpty());
            assertEquals(2, log.size());
            service2.close();
        }

        @Test
        void replayIsDeterministic() throws InterruptedException {
            var log = new RecordingCommandLog();
            var writer = new OrderService(log, NO_OP_OUTPUT);
            seed(writer, 0, 1, 2, 3, 4, 5, 6, 7, 8);
            submit(writer, sell(1, 100, 5), 16);
            submit(writer, sell(2, 101, 7), 17);
            submit(writer, buy(3, 100, 4), 18);
            submit(writer, buy(4, 102, 6), 19);
            submit(writer, sell(5, 99, 3), 20);
            writer.close();

            var outputA = new RecordingOutput();
            var outputB = new RecordingOutput();
            var serviceA = new OrderService(log.copy(), outputA);
            var serviceB = new OrderService(log.copy(), outputB);
            assertEquals(serviceA.lastSourceOffset(), serviceB.lastSourceOffset());
            var replayedA = outputA.drain();
            assertEquals(replayedA, outputB.drain());
            assertEquals(
                    List.of(new Match(0, 1, 2, 3, Side.BUY, 100, 4), new Match(0, 1, 3, 4, Side.BUY, 100, 1)),
                    matches(replayedA).subList(0, 2));

            var probesA = probeSequence(serviceA, outputA);
            var probesB = probeSequence(serviceB, outputB);
            assertEquals(probesA, probesB);
            assertEquals(serviceA.lastSourceOffset(), serviceB.lastSourceOffset());
            for (long userId : new long[] {1, 2, 3, 4, 5, 6, 7, 8}) {
                assertEquals(serviceA.ledger().cashOf(userId), serviceB.ledger().cashOf(userId));
                assertEquals(
                        serviceA.ledger().assetOf(userId), serviceB.ledger().assetOf(userId));
            }
            serviceA.close();
            serviceB.close();
        }

        @Test
        void replayedFactsAndTimestampsAreIdenticalToTheOriginals() throws InterruptedException {
            var log = new RecordingCommandLog();
            var original = new RecordingOutput();
            var ticking = new AtomicLong(1_000);
            var writer = new OrderService(log, original, ticking::getAndIncrement);
            seed(writer, 0, 7, 9);
            submit(writer, sell(7, 100, 5), 10);
            submit(writer, buy(9, 101, 8, 1), 11);
            submit(writer, new CancelOrderCommand(9, 1), 12);
            submit(writer, sell(55, 100, 5), 13);
            writer.close();

            var output = new RecordingOutput();
            var recovered = new OrderService(log, output, () -> 42);
            assertEquals(original.drainEmitted(), output.drainEmitted());
            recovered.close();
        }
    }
}
