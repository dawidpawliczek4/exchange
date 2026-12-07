package com.dawidpawliczek.engine.application;

import static com.dawidpawliczek.engine.application.OrderServiceFixtures.SEED;
import static com.dawidpawliczek.engine.application.OrderServiceFixtures.buy;
import static com.dawidpawliczek.engine.application.OrderServiceFixtures.seed;
import static com.dawidpawliczek.engine.application.OrderServiceFixtures.sell;
import static com.dawidpawliczek.engine.application.OrderServiceFixtures.submit;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dawidpawliczek.contracts.Asset;
import com.dawidpawliczek.contracts.Side;
import com.dawidpawliczek.contracts.command.DepositCommand;
import com.dawidpawliczek.engine.fact.Accepted;
import com.dawidpawliczek.engine.fact.BalanceChanged;
import com.dawidpawliczek.engine.fact.Matched;
import com.dawidpawliczek.engine.fact.Rested;
import com.dawidpawliczek.engine.ports.SnapshotStore;
import com.dawidpawliczek.engine.wire.SnapshotCodec;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(10)
class OrderServiceCheckpointTest {

    private static final class BlockingSnapshotStore implements SnapshotStore {
        final CountDownLatch saving = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        @Override
        public void save(byte[] snapshot) {
            saving.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("save interrupted", e);
            }
        }

        @Override
        public Optional<byte[]> load() {
            return Optional.empty();
        }
    }

    private static OrderService serviceWithOneRestingSell(
            RecordingCommandLog log, RecordingOutput output, SnapshotStore store) throws InterruptedException {
        var service = new OrderService(log, output, store, () -> 42);
        seed(service, 0, 7);
        submit(service, sell(7, 1, 100, 5), 10);
        return service;
    }

    private static void deposits(OrderService service, long firstOffset, int count) throws InterruptedException {
        for (int i = 0; i < count; i++) {
            submit(service, new DepositCommand(7, firstOffset + i, Asset.QUOTE, SEED), firstOffset + i);
        }
    }

    @Test
    void recoveryLoadsTheLatestSnapshotAndReplaysOnlyTheJournalTail() throws InterruptedException {
        var log = new RecordingCommandLog();
        var store = new RecordingSnapshotStore();
        var original = new RecordingOutput();
        var writer = new OrderService(log, original, store, () -> 42);
        seed(writer, 0, 7, 9);
        submit(writer, sell(7, 1, 100, 5), 10);
        writer.requestCheckpoint().join();
        submit(writer, buy(9, 1, 100, 3), 11);
        writer.close();

        var output = new RecordingOutput();
        var recovered = new OrderService(log, output, store, () -> 42);
        assertEquals(
                List.of(
                        new Accepted(1, 9, 1, Side.BUY, 100, false, 3),
                        new Matched(0, 7, 1, 1, 9, 1, Side.BUY, 100, 3),
                        new BalanceChanged(9, Asset.QUOTE, SEED - 300, 0),
                        new BalanceChanged(9, Asset.BASE, SEED + 3, 0),
                        new BalanceChanged(7, Asset.QUOTE, SEED + 300, 0),
                        new BalanceChanged(7, Asset.BASE, SEED - 5, 2)),
                output.drainAll());
        assertEquals(original.factCount(), output.factCount());
        assertEquals(11, recovered.lastSourceOffset());

        submit(recovered, buy(9, 2, 100, 5), 12);
        assertEquals(
                List.of(
                        new Accepted(2, 9, 2, Side.BUY, 100, false, 5),
                        new Matched(0, 7, 1, 2, 9, 2, Side.BUY, 100, 2),
                        new Rested(2, 9, 2, Side.BUY, 100, 3),
                        new BalanceChanged(9, Asset.QUOTE, SEED - 800, 300),
                        new BalanceChanged(9, Asset.BASE, SEED + 5, 0),
                        new BalanceChanged(7, Asset.QUOTE, SEED + 500, 0),
                        new BalanceChanged(7, Asset.BASE, SEED - 5, 0)),
                output.drainAll());

        recovered.requestCheckpoint().join();
        recovered.close();
        var snapshot = SnapshotCodec.decode(store.stored());
        assertEquals(7, log.size());
        assertEquals(7, snapshot.walPosition());
        assertEquals(12, snapshot.sourceWatermark());

        var secondOutput = new RecordingOutput();
        var recoveredAgain = new OrderService(log, secondOutput, store, () -> 42);
        assertTrue(secondOutput.drainAll().isEmpty());
        recoveredAgain.close();
    }

    @Test
    void failedCheckpointFailsItsRequestAndTheWriterKeepsMatching() throws InterruptedException {
        var output = new RecordingOutput();
        var store = new RecordingSnapshotStore();
        var service = new OrderService(new RecordingCommandLog(), output, store);
        seed(service, 0, 7);
        output.drainAll();

        store.failSaves(true);
        var failed = service.requestCheckpoint();
        assertThrows(CompletionException.class, failed::join);

        submit(service, sell(7, 1, 100, 5), 10);
        assertEquals(
                List.of(
                        new Accepted(0, 7, 1, Side.SELL, 100, false, 5),
                        new Rested(0, 7, 1, Side.SELL, 100, 5),
                        new BalanceChanged(7, Asset.BASE, SEED - 5, 5)),
                output.drainAll());

        store.failSaves(false);
        service.requestCheckpoint().join();
        assertNotNull(store.stored());
        service.close();
    }

    @Test
    void checkpointDiscardsTheJournalBeforeTheSnapshotPosition() throws InterruptedException {
        var log = new RecordingCommandLog();
        var store = new RecordingSnapshotStore();
        var service = serviceWithOneRestingSell(log, new RecordingOutput(), store);

        service.requestCheckpoint().join();
        service.close();

        long covered = SnapshotCodec.decode(store.stored()).walPosition();
        assertEquals(log.size(), covered);
        assertEquals(List.of(covered), log.discardedBefore());
    }

    @Test
    void aFailedDiscardStillCompletesTheCheckpoint() throws InterruptedException {
        var log = new RecordingCommandLog();
        var store = new RecordingSnapshotStore();
        var output = new RecordingOutput();
        var service = new OrderService(log, output, store);
        seed(service, 0, 7);
        output.drainAll();
        log.failDiscards(true);

        service.requestCheckpoint().join();

        assertNotNull(store.stored());
        submit(service, sell(7, 1, 100, 5), 10);
        assertEquals(
                List.of(
                        new Accepted(0, 7, 1, Side.SELL, 100, false, 5),
                        new Rested(0, 7, 1, Side.SELL, 100, 5),
                        new BalanceChanged(7, Asset.BASE, SEED - 5, 5)),
                output.drainAll());
        service.close();
    }

    @Test
    void aFailedSnapshotDiscardsNothing() throws InterruptedException {
        var log = new RecordingCommandLog();
        var store = new RecordingSnapshotStore();
        var service = serviceWithOneRestingSell(log, new RecordingOutput(), store);
        store.failSaves(true);

        var failed = service.requestCheckpoint();

        assertThrows(CompletionException.class, failed::join);
        assertEquals(List.of(), log.discardedBefore());
        service.close();
    }

    @Test
    void aCheckpointIsTakenEveryNRecords() throws InterruptedException {
        var log = new RecordingCommandLog();
        var store = new RecordingSnapshotStore();
        var service = new OrderService(log, new RecordingOutput(), store, () -> 42, 3);

        deposits(service, 0, 7);
        service.close();

        assertEquals(2, store.saveAttempts());
        assertEquals(6, SnapshotCodec.decode(store.stored()).walPosition());
        assertEquals(List.of(3L, 6L), log.discardedBefore());
    }

    @Test
    void recordsReplayedAtStartupCountTowardTheNextCheckpoint() throws InterruptedException {
        var log = new RecordingCommandLog();
        var store = new RecordingSnapshotStore();
        var writer = new OrderService(log, new RecordingOutput(), store, () -> 42);
        deposits(writer, 0, 5);
        writer.close();

        var recovered = new OrderService(log, new RecordingOutput(), store, () -> 42, 4);
        store.awaitSaveAttempts(1);
        recovered.close();

        assertEquals(1, store.saveAttempts());
        assertEquals(5, SnapshotCodec.decode(store.stored()).walPosition());
    }

    @Test
    void aFailedAutomaticCheckpointIsRetriedAfterNMoreRecords() throws InterruptedException {
        var store = new RecordingSnapshotStore();
        var service = new OrderService(new RecordingCommandLog(), new RecordingOutput(), store, () -> 42, 2);
        store.failSaves(true);

        deposits(service, 0, 3);
        assertEquals(1, store.saveAttempts());

        store.failSaves(false);
        deposits(service, 3, 1);
        service.close();

        assertEquals(2, store.saveAttempts());
        assertEquals(4, SnapshotCodec.decode(store.stored()).walPosition());
    }

    @Test
    void aRequestedCheckpointRestartsTheCount() throws InterruptedException {
        var store = new RecordingSnapshotStore();
        var service = new OrderService(new RecordingCommandLog(), new RecordingOutput(), store, () -> 42, 3);

        deposits(service, 0, 2);
        service.requestCheckpoint().join();
        deposits(service, 2, 2);
        service.close();

        assertEquals(1, store.saveAttempts());
        assertEquals(2, SnapshotCodec.decode(store.stored()).walPosition());
    }

    @Test
    void aRequestReturnsThePositionAndTheSize() throws InterruptedException {
        var log = new RecordingCommandLog();
        var store = new RecordingSnapshotStore();
        var service = serviceWithOneRestingSell(log, new RecordingOutput(), store);

        var result = service.requestCheckpoint().join();
        service.close();

        assertEquals(log.size(), result.journalPosition());
        assertEquals(store.stored().length, result.bytes());
    }

    @Test
    void appendsCarryThePositionAcrossARestart() throws InterruptedException {
        var log = new RecordingCommandLog();
        var store = new RecordingSnapshotStore();
        var writer = serviceWithOneRestingSell(log, new RecordingOutput(), store);
        writer.requestCheckpoint().join();
        submit(writer, sell(7, 2, 100, 1), 11);
        writer.close();
        long covered = SnapshotCodec.decode(store.stored()).walPosition();
        int journaled = log.size();

        var recovered = new OrderService(log, new RecordingOutput(), store, () -> 42);
        submit(recovered, sell(7, 3, 100, 1), 12);
        recovered.close();

        assertEquals(journaled - 1, covered);
        assertEquals(covered, log.replayedFrom());
        assertEquals(LongStream.rangeClosed(0, journaled).boxed().toList(), log.positions());
    }

    @Test
    void snapshotThatDoesNotMatchTheJournalStopsStartup() throws InterruptedException {
        var log = new RecordingCommandLog();
        var store = new RecordingSnapshotStore();
        var writer = serviceWithOneRestingSell(log, new RecordingOutput(), store);
        writer.requestCheckpoint().join();
        writer.close();

        byte[] corrupted = store.stored();
        corrupted[corrupted.length / 2] ^= 1;
        assertThrows(
                IllegalStateException.class,
                () -> new OrderService(log, new RecordingOutput(), new RecordingSnapshotStore(corrupted)));

        assertThrows(
                IllegalStateException.class,
                () -> new OrderService(new RecordingCommandLog(), new RecordingOutput(), store));
    }

    @Test
    void oneRequestAtATimeAndEveryRequestCompletes() throws InterruptedException {
        var store = new BlockingSnapshotStore();
        var service = new OrderService(new RecordingCommandLog(), new RecordingOutput(), store);

        var first = service.requestCheckpoint();
        store.saving.await();
        assertTrue(service.requestCheckpoint().isCompletedExceptionally());

        var closing = new Thread(service::close);
        closing.start();
        store.release.countDown();
        closing.join();

        assertTrue(first.isDone());
        assertFalse(first.isCompletedExceptionally());
        assertTrue(service.requestCheckpoint().isCompletedExceptionally());
    }
}
