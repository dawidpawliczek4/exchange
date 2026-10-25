package com.dawidpawliczek.engine.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dawidpawliczek.contracts.Asset;
import com.dawidpawliczek.contracts.Side;
import com.dawidpawliczek.contracts.command.CancelOrderCommand;
import com.dawidpawliczek.contracts.command.Command;
import com.dawidpawliczek.contracts.command.DepositCommand;
import com.dawidpawliczek.contracts.command.PlaceOrderCommand;
import com.dawidpawliczek.engine.fact.Accepted;
import com.dawidpawliczek.engine.fact.BalanceChanged;
import com.dawidpawliczek.engine.fact.CancelFailed;
import com.dawidpawliczek.engine.fact.Deposited;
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
    }

    private static void submit(OrderService service, Command cmd, long offset) throws InterruptedException {
        service.submit(cmd, offset).join();
    }

    private static void seed(OrderService service, long offset, long... userIds) throws InterruptedException {
        for (long userId : userIds) {
            submit(service, new DepositCommand(userId, 1, Asset.QUOTE, SEED), offset++);
            submit(service, new DepositCommand(userId, 2, Asset.BASE, SEED), offset++);
        }
    }

    private static PlaceOrderCommand sell(long userId, long clientOrderId, long price, long quantity) {
        return new PlaceOrderCommand(userId, clientOrderId, Side.SELL, price, false, quantity);
    }

    private static PlaceOrderCommand buy(long userId, long clientOrderId, long price, long quantity) {
        return new PlaceOrderCommand(userId, clientOrderId, Side.BUY, price, false, quantity);
    }

    private static Job job(Command cmd, long offset) {
        return new Job(cmd, offset, new CompletableFuture<>());
    }

    @Test
    void acceptedPlaceCarriesEngineOrderId() throws InterruptedException {
        var output = new RecordingOutput();
        var service = new OrderService(new RecordingCommandLog(), output);
        seed(service, 0, 7);
        output.drainAll();

        submit(service, sell(7, 1, 100, 5), 10);
        submit(service, sell(7, 2, 100, 5), 11);

        assertEquals(
                List.of(
                        new Accepted(0, 7, 1, Side.SELL, 100, false, 5),
                        new Rested(0, 7, 1, Side.SELL, 100, 5),
                        new BalanceChanged(7, Asset.BASE, SEED - 5, 5),
                        new Accepted(1, 7, 2, Side.SELL, 100, false, 5),
                        new Rested(1, 7, 2, Side.SELL, 100, 5),
                        new BalanceChanged(7, Asset.BASE, SEED - 10, 10)),
                output.drainAll());
        service.close();
    }

    @Nested
    class Batched {

        @Test
        void batchAppliesCommandsInOrderWithOneEmitEach() throws InterruptedException {
            var log = new RecordingCommandLog();
            var output = new RecordingOutput();
            var service = new OrderService(log, output);
            seed(service, 0, 7, 9);
            output.drainAll();

            var depositJob = job(new DepositCommand(42, 77, Asset.QUOTE, 1000), 10);
            var brokeJob = job(buy(55, 1, 100, 5), 11);
            var sellJob = job(sell(7, 1, 100, 5), 12);
            var buyJob = job(buy(9, 1, 100, 5), 13);
            service.processBatch(List.of(depositJob, brokeJob, sellJob, buyJob));

            for (var j : List.of(depositJob, brokeJob, sellJob, buyJob)) {
                assertTrue(j.result().isDone());
            }
            assertEquals(
                    List.of(
                            List.of(
                                    new Deposited(42, 77, Asset.QUOTE, 1000),
                                    new BalanceChanged(42, Asset.QUOTE, 1000, 0)),
                            List.of(new Rejected(55, 1, RejectReason.NSF)),
                            List.of(
                                    new Accepted(1, 7, 1, Side.SELL, 100, false, 5),
                                    new Rested(1, 7, 1, Side.SELL, 100, 5),
                                    new BalanceChanged(7, Asset.BASE, SEED - 5, 5)),
                            List.of(
                                    new Accepted(2, 9, 1, Side.BUY, 100, false, 5),
                                    new Matched(1, 7, 1, 2, 9, 1, Side.BUY, 100, 5),
                                    new BalanceChanged(9, Asset.QUOTE, SEED - 500, 0),
                                    new BalanceChanged(9, Asset.BASE, SEED + 5, 0),
                                    new BalanceChanged(7, Asset.QUOTE, SEED + 500, 0),
                                    new BalanceChanged(7, Asset.BASE, SEED - 5, 0))),
                    output.drainEmitted().stream().map(Emitted::facts).toList());
            assertEquals(8, log.size());
            assertEquals(13, service.lastSourceOffset());
            service.close();
        }

        @Test
        void cancelBeforePlaceInOneBatchCompletesBothFutures() throws InterruptedException {
            var log = new RecordingCommandLog();
            var output = new RecordingOutput();
            var service = new OrderService(log, output);
            seed(service, 0, 7);
            output.drainAll();

            var cancelJob = job(new CancelOrderCommand(9, 999), 10);
            var placeJob = job(sell(7, 1, 100, 5), 11);
            service.processBatch(List.of(cancelJob, placeJob));

            assertTrue(cancelJob.result().isDone());
            assertTrue(placeJob.result().isDone());
            assertEquals(
                    List.of(
                            List.of(new CancelFailed(9, 999)),
                            List.of(
                                    new Accepted(0, 7, 1, Side.SELL, 100, false, 5),
                                    new Rested(0, 7, 1, Side.SELL, 100, 5),
                                    new BalanceChanged(7, Asset.BASE, SEED - 5, 5))),
                    output.drainEmitted().stream().map(Emitted::facts).toList());
            assertEquals(4, log.size());
            assertEquals(11, service.lastSourceOffset());
            service.close();
        }

        @Test
        void duplicateOffsetInsideOneBatchIsDropped() throws InterruptedException {
            var log = new RecordingCommandLog();
            var output = new RecordingOutput();
            var service = new OrderService(log, output);
            seed(service, 0, 7, 9);
            output.drainAll();

            var sellJob = job(sell(7, 1, 100, 5), 10);
            var duplicateJob = job(sell(7, 2, 100, 5), 10);
            var buyJob = job(buy(9, 1, 100, 5), 11);
            service.processBatch(List.of(sellJob, duplicateJob, buyJob));

            assertTrue(duplicateJob.result().isDone());
            assertEquals(
                    List.of(
                            List.of(
                                    new Accepted(0, 7, 1, Side.SELL, 100, false, 5),
                                    new Rested(0, 7, 1, Side.SELL, 100, 5),
                                    new BalanceChanged(7, Asset.BASE, SEED - 5, 5)),
                            List.of(
                                    new Accepted(1, 9, 1, Side.BUY, 100, false, 5),
                                    new Matched(0, 7, 1, 1, 9, 1, Side.BUY, 100, 5),
                                    new BalanceChanged(9, Asset.QUOTE, SEED - 500, 0),
                                    new BalanceChanged(9, Asset.BASE, SEED + 5, 0),
                                    new BalanceChanged(7, Asset.QUOTE, SEED + 500, 0),
                                    new BalanceChanged(7, Asset.BASE, SEED - 5, 0))),
                    output.drainEmitted().stream().map(Emitted::facts).toList());
            assertEquals(6, log.size());
            assertEquals(11, service.lastSourceOffset());
            service.close();
        }
    }

    @Nested
    class Recovery {

        @Test
        void rebuildsIdCounterAndWatermark() throws InterruptedException {
            var log = new RecordingCommandLog();
            var service1 = new OrderService(log, NO_OP_OUTPUT);
            seed(service1, 0, 7, 8, 9);
            submit(service1, sell(7, 1, 100, 5), 10);
            submit(service1, sell(8, 1, 101, 5), 11);
            service1.close();

            var output = new RecordingOutput();
            var service2 = new OrderService(log, output);
            assertEquals(11, service2.lastSourceOffset());
            output.drainAll();

            submit(service2, buy(9, 1, 101, 10), 12);
            assertEquals(
                    List.of(
                            new Accepted(2, 9, 1, Side.BUY, 101, false, 10),
                            new Matched(0, 7, 1, 2, 9, 1, Side.BUY, 100, 5),
                            new Matched(1, 8, 1, 2, 9, 1, Side.BUY, 101, 5),
                            new BalanceChanged(9, Asset.QUOTE, SEED - 1005, 0),
                            new BalanceChanged(9, Asset.BASE, SEED + 10, 0),
                            new BalanceChanged(7, Asset.QUOTE, SEED + 500, 0),
                            new BalanceChanged(7, Asset.BASE, SEED - 5, 0),
                            new BalanceChanged(8, Asset.QUOTE, SEED + 505, 0),
                            new BalanceChanged(8, Asset.BASE, SEED - 5, 0)),
                    output.drainAll());
            assertEquals(12, service2.lastSourceOffset());
            service2.close();
        }

        @Test
        void duplicateOffsetIsDropped() throws InterruptedException {
            var log = new RecordingCommandLog();
            var output = new RecordingOutput();
            var service = new OrderService(log, output);
            seed(service, 0, 7, 9);
            output.drainAll();

            submit(service, sell(7, 1, 100, 5), 10);
            submit(service, sell(7, 2, 100, 5), 10);
            assertEquals(
                    List.of(
                            new Accepted(0, 7, 1, Side.SELL, 100, false, 5),
                            new Rested(0, 7, 1, Side.SELL, 100, 5),
                            new BalanceChanged(7, Asset.BASE, SEED - 5, 5)),
                    output.drainAll());
            assertEquals(5, log.size());

            submit(service, buy(9, 1, 100, 5), 11);
            assertEquals(
                    List.of(
                            new Accepted(1, 9, 1, Side.BUY, 100, false, 5),
                            new Matched(0, 7, 1, 1, 9, 1, Side.BUY, 100, 5),
                            new BalanceChanged(9, Asset.QUOTE, SEED - 500, 0),
                            new BalanceChanged(9, Asset.BASE, SEED + 5, 0),
                            new BalanceChanged(7, Asset.QUOTE, SEED + 500, 0),
                            new BalanceChanged(7, Asset.BASE, SEED - 5, 0)),
                    output.drainAll());
            service.close();

            var recoveredOutput = new RecordingOutput();
            var recovered = new OrderService(log, recoveredOutput);
            assertEquals(11, recovered.lastSourceOffset());
            recoveredOutput.drainAll();

            submit(recovered, sell(7, 3, 100, 5), 11);
            assertTrue(recoveredOutput.drainAll().isEmpty());
            assertEquals(6, log.size());
            recovered.close();
        }

        @Test
        void replayIsDeterministic() throws InterruptedException {
            var log = new RecordingCommandLog();
            var writer = new OrderService(log, NO_OP_OUTPUT);
            seed(writer, 0, 1, 2, 3, 4, 5, 6, 7, 8);
            submit(writer, sell(1, 1, 100, 5), 16);
            submit(writer, sell(2, 1, 101, 7), 17);
            submit(writer, buy(3, 1, 100, 4), 18);
            submit(writer, buy(4, 1, 102, 6), 19);
            submit(writer, sell(5, 1, 99, 3), 20);
            writer.close();

            var outputA = new RecordingOutput();
            var outputB = new RecordingOutput();
            var serviceA = new OrderService(log.copy(), outputA, () -> 42);
            var serviceB = new OrderService(log.copy(), outputB, () -> 42);
            assertEquals(serviceA.lastSourceOffset(), serviceB.lastSourceOffset());
            assertEquals(outputA.drainEmitted(), outputB.drainEmitted());

            var probes = List.of(buy(6, 1, 99, 3), buy(7, 1, 101, 4), sell(8, 1, 100, 2));
            long offset = 21;
            for (var probe : probes) {
                submit(serviceA, probe, offset);
                submit(serviceB, probe, offset);
                offset++;
            }
            assertEquals(outputA.drainEmitted(), outputB.drainEmitted());
            assertEquals(serviceA.lastSourceOffset(), serviceB.lastSourceOffset());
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
            submit(writer, sell(7, 1, 100, 5), 10);
            submit(writer, buy(9, 1, 101, 8), 11);
            submit(writer, new CancelOrderCommand(9, 1), 12);
            submit(writer, sell(55, 1, 100, 5), 13);
            writer.close();

            var output = new RecordingOutput();
            var recovered = new OrderService(log, output, () -> 42);
            assertEquals(original.drainEmitted(), output.drainEmitted());
            recovered.close();
        }
    }
}
