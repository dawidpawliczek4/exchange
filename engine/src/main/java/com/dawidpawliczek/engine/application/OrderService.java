package com.dawidpawliczek.engine.application;

import com.dawidpawliczek.contracts.command.CancelOrderCommand;
import com.dawidpawliczek.contracts.command.Command;
import com.dawidpawliczek.contracts.command.DepositCommand;
import com.dawidpawliczek.contracts.command.PlaceOrderCommand;
import com.dawidpawliczek.engine.ports.CommandLog;
import com.dawidpawliczek.engine.ports.EngineOutput;
import com.dawidpawliczek.engine.ports.SnapshotStore;
import com.dawidpawliczek.engine.wire.CancelRecord;
import com.dawidpawliczek.engine.wire.DepositRecord;
import com.dawidpawliczek.engine.wire.PlaceRecord;
import com.dawidpawliczek.engine.wire.Snapshot;
import com.dawidpawliczek.engine.wire.SnapshotCodec;
import com.dawidpawliczek.engine.wire.WalCodec;
import com.dawidpawliczek.engine.wire.WalRecord;
import java.lang.System.Logger.Level;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

public final class OrderService {

    private static final System.Logger log = System.getLogger(OrderService.class.getName());

    private final Engine engine = new Engine();
    private final CommandLog commandLog;
    private final EngineOutput output;
    private final SnapshotStore snapshotStore;
    private final LongSupplier clock;
    private final long checkpointEveryRecords;

    private final BlockingQueue<Job> queue = new ArrayBlockingQueue<>(1 << 16);
    private final AtomicReference<CompletableFuture<CheckpointResult>> checkpointRequest = new AtomicReference<>();
    private final Thread writerThread;
    private volatile boolean running = true;
    private volatile long sourceWatermark = -1;
    private long journalPosition = 0;
    private long lastCheckpointAttempt = 0;

    private record Staged(Job job, WalRecord record) {}

    record Job(Command cmd, long sourceOffset, CompletableFuture<Void> result) {}

    public OrderService(CommandLog commandLog, EngineOutput output, SnapshotStore snapshotStore) {
        this(commandLog, output, snapshotStore, System::currentTimeMillis, 0);
    }

    public OrderService(CommandLog commandLog, EngineOutput output, SnapshotStore snapshotStore, LongSupplier clock) {
        this(commandLog, output, snapshotStore, clock, 0);
    }

    public OrderService(
            CommandLog commandLog,
            EngineOutput output,
            SnapshotStore snapshotStore,
            LongSupplier clock,
            long checkpointEveryRecords) {
        if (checkpointEveryRecords < 0) {
            throw new IllegalArgumentException("checkpoint interval must not be negative: " + checkpointEveryRecords);
        }
        this.checkpointEveryRecords = checkpointEveryRecords;
        this.commandLog = commandLog;
        this.output = output;
        this.snapshotStore = snapshotStore;
        this.clock = clock;
        recover();
        this.writerThread = new Thread(this::writerLoop, "matching-writer");
        this.writerThread.start();
    }

    public CompletableFuture<Void> submit(Command cmd, long sourceOffset) throws InterruptedException {
        if (!running) return CompletableFuture.failedFuture(new IllegalStateException("engine stopped"));
        CompletableFuture<Void> box = new CompletableFuture<>();
        var job = new Job(cmd, sourceOffset, box);
        queue.put(job);
        if (!running && queue.remove(job)) {
            box.completeExceptionally(new IllegalStateException("engine stopped"));
        }
        return box;
    }

    public CompletableFuture<CheckpointResult> requestCheckpoint() {
        var request = new CompletableFuture<CheckpointResult>();
        if (!checkpointRequest.compareAndSet(null, request)) {
            return CompletableFuture.failedFuture(new IllegalStateException("checkpoint already requested"));
        }
        if (!running && checkpointRequest.compareAndSet(request, null)) {
            request.completeExceptionally(new IllegalStateException("engine stopped"));
        }
        return request;
    }

    public long lastSourceOffset() {
        return sourceWatermark;
    }

    public void close() {
        try {
            running = false;
            writerThread.join();
            log.log(Level.INFO, "engine stopped at journal position " + journalPosition);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void writerLoop() {
        List<Job> batch = new ArrayList<>(1024);
        try {
            while (running) {
                batch.clear();
                var first = queue.poll(50, TimeUnit.MILLISECONDS);
                if (first != null) {
                    batch.add(first);
                    queue.drainTo(batch);
                    processBatch(batch);
                }
                checkpointIfDue();
            }
        } catch (Exception e) {
            log.log(Level.ERROR, "writer thread stopped", e);
        } finally {
            final var exception = new IllegalStateException("engine stopped");
            running = false;

            for (Job j : batch) j.result().completeExceptionally(exception);
            List<Job> leftover = new ArrayList<>();
            queue.drainTo(leftover);
            for (Job j : leftover) j.result().completeExceptionally(exception);

            var pending = checkpointRequest.getAndSet(null);
            if (pending != null) pending.completeExceptionally(exception);
        }
    }

    void processBatch(List<Job> batch) {
        long maxOffset = sourceWatermark;

        List<Staged> staged = new ArrayList<>(batch.size());

        for (Job job : batch) {
            if (job.sourceOffset() <= maxOffset) {
                job.result().complete(null);
                continue;
            }

            long timestamp = clock.getAsLong();
            WalRecord record =
                    switch (job.cmd()) {
                        case CancelOrderCommand c ->
                            new CancelRecord(c.clientOrderId(), c.userId(), job.sourceOffset(), timestamp);
                        case PlaceOrderCommand c ->
                            new PlaceRecord(
                                    c.userId(),
                                    c.clientOrderId(),
                                    c.side(),
                                    c.price(),
                                    c.market(),
                                    c.quantity(),
                                    c.selfTradePrevention(),
                                    job.sourceOffset(),
                                    timestamp);
                        case DepositCommand c ->
                            new DepositRecord(
                                    c.userId(),
                                    c.clientDepositId(),
                                    c.asset(),
                                    c.quantity(),
                                    job.sourceOffset(),
                                    timestamp);
                    };
            commandLog.append(journalPosition, WalCodec.encode(record));
            journalPosition++;
            staged.add(new Staged(job, record));
            maxOffset = job.sourceOffset();
        }

        commandLog.sync();
        sourceWatermark = maxOffset;

        for (Staged s : staged) {
            output.emit(s.record().timestamp(), engine.apply(s.record()));
            s.job().result().complete(null);
        }
    }

    private void checkpointIfDue() {
        var request = checkpointRequest.get();
        boolean intervalPassed =
                checkpointEveryRecords > 0 && journalPosition - lastCheckpointAttempt >= checkpointEveryRecords;
        if (request == null && !intervalPassed) return;
        long started = System.nanoTime();
        lastCheckpointAttempt = journalPosition;
        try {
            int size = checkpoint();
            var result = new CheckpointResult(journalPosition, size, millisSince(started));
            log.log(
                    Level.INFO,
                    "checkpoint at journal position " + result.journalPosition() + ": " + result.bytes() + " bytes in "
                            + result.millis() + " ms");
            if (request != null) {
                checkpointRequest.set(null);
                request.complete(result);
            }
        } catch (Exception e) {
            log.log(Level.WARNING, "checkpoint at journal position " + journalPosition + " failed", e);
            if (request != null) {
                checkpointRequest.set(null);
                request.completeExceptionally(e);
            }
        }
    }

    private int checkpoint() {
        byte[] snapshot = SnapshotCodec.encode(
                output.checkpoint(),
                engine.nextOrderId(),
                sourceWatermark,
                journalPosition,
                engine.ledger().wallets(),
                engine.orderBook().bids(),
                engine.orderBook().asks());
        snapshotStore.save(snapshot);
        try {
            commandLog.discardBefore(journalPosition);
        } catch (Exception e) {
            log.log(Level.WARNING, "journal before position " + journalPosition + " was not discarded", e);
        }
        return snapshot.length;
    }

    private void recover() {
        long started = System.nanoTime();
        long covered = restoreSnapshot();
        long end = commandLog.replay(covered, payload -> {
            var record = WalCodec.decode(payload);
            sourceWatermark = Math.max(sourceWatermark, record.sourceOffset());
            output.emit(record.timestamp(), engine.apply(record));
        });
        if (end < covered) {
            throw new IllegalStateException("journal holds " + end + " records, the snapshot covers " + covered);
        }
        journalPosition = end;
        lastCheckpointAttempt = covered;
        log.log(
                Level.INFO,
                "recovered to journal position " + journalPosition + ": replayed " + (journalPosition - covered)
                        + " records in " + millisSince(started) + " ms");
    }

    private long restoreSnapshot() {
        var stored = snapshotStore.load();
        if (stored.isEmpty()) {
            log.log(Level.INFO, "no snapshot, replaying the journal from its start");
            return 0;
        }
        Snapshot snapshot;
        try {
            snapshot = SnapshotCodec.decode(stored.get());
        } catch (Exception e) {
            throw new IllegalStateException("snapshot is unreadable", e);
        }
        output.restore(snapshot.outputState());
        engine.restore(snapshot.nextOrderId(), snapshot.wallets(), snapshot.orders());
        sourceWatermark = snapshot.sourceWatermark();
        log.log(Level.INFO, "restored the snapshot at journal position " + snapshot.walPosition());
        return snapshot.walPosition();
    }

    private static long millisSince(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000;
    }
}
