package com.dawidpawliczek.engine.application;

import com.dawidpawliczek.contracts.command.CancelOrderCommand;
import com.dawidpawliczek.contracts.command.Command;
import com.dawidpawliczek.contracts.command.DepositCommand;
import com.dawidpawliczek.contracts.command.PlaceOrderCommand;
import com.dawidpawliczek.engine.domain.Order;
import com.dawidpawliczek.engine.ports.CommandLog;
import com.dawidpawliczek.engine.ports.EngineOutput;
import com.dawidpawliczek.engine.wire.CancelRecord;
import com.dawidpawliczek.engine.wire.DepositRecord;
import com.dawidpawliczek.engine.wire.PlaceRecord;
import com.dawidpawliczek.engine.wire.SnapshotCodec;
import com.dawidpawliczek.engine.wire.WalCodec;
import com.dawidpawliczek.engine.wire.WalRecord;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

record Job(Command cmd, long sourceOffset, CompletableFuture<Void> result) {}

public final class OrderService {

    private final Engine engine = new Engine();
    private final AtomicLong counter = new AtomicLong(0);
    private final CommandLog commandLog;
    private final EngineOutput output;
    private final LongSupplier clock;

    private final BlockingQueue<Job> queue = new ArrayBlockingQueue<>(1 << 16);
    private final Thread writerThread;
    private volatile boolean running = true;
    private volatile long sourceWatermark = -1;
    private volatile boolean shouldCheckpoint = false;
    private long walRecords = 0;

    private record Staged(Job job, WalRecord record) {}

    public OrderService(CommandLog commandLog, EngineOutput output) {
        this(commandLog, output, System::currentTimeMillis);
    }

    public OrderService(CommandLog commandLog, EngineOutput output, LongSupplier clock) {
        this.commandLog = commandLog;
        this.output = output;
        this.clock = clock;
        recover();
        this.writerThread = new Thread(this::writerLoop, "matching-writer");
        this.writerThread.start();
    }

    public CompletableFuture<Void> submit(Command cmd, long sourceOffset) throws InterruptedException {
        if (!running) return CompletableFuture.failedFuture(new IllegalStateException("engine stopped"));
        CompletableFuture<Void> box = new CompletableFuture<>();
        queue.put(new Job(cmd, sourceOffset, box));
        return box;
    }

    public long lastSourceOffset() {
        return sourceWatermark;
    }

    public void close() {
        running = false;
        writerThread.interrupt();
        try {
            writerThread.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    void writerLoop() {
        List<Job> batch = new ArrayList<>(1024);
        while (running) {
            try {
                batch.clear();
                var first = queue.poll(50, TimeUnit.MILLISECONDS);
                if (first != null) {
                    batch.add(first);
                    queue.drainTo(batch);
                    processBatch(batch);
                }

                if (shouldCheckpoint) {
                    shouldCheckpoint = false;
                    checkpoint();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                running = false;
                for (Job j : batch) j.result().completeExceptionally(e);

                List<Job> leftover = new ArrayList<>();
                queue.drainTo(leftover);
                for (Job j : leftover) j.result().completeExceptionally(e);
            }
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
                                    new Order(
                                            counter.getAndIncrement(),
                                            c.userId(),
                                            c.clientOrderId(),
                                            c.side(),
                                            c.price(),
                                            c.market(),
                                            c.quantity()),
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
            commandLog.append(WalCodec.encode(record));
            walRecords++;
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

    private void checkpoint() {
        try {
            var outputState = output.checkpoint();
            var wallets = engine.ledger().wallets();
            var bids = engine.orderBook().bids();
            var asks = engine.orderBook().asks();
            long nextOrderId = counter.get();
            long watermark = sourceWatermark;

            var encoded = SnapshotCodec.encode(outputState, nextOrderId, watermark, walRecords, wallets, bids, asks);
            // file write(encoded)
            // podmien nazwy plikow
        } catch (Exception e) {
            // log
        }
    }

    private void recover() {
        commandLog.replay(payload -> {
            var record = WalCodec.decode(payload);
            if (record instanceof PlaceRecord r) {
                counter.set(r.order().id() + 1);
            }
            sourceWatermark = Math.max(sourceWatermark, record.sourceOffset());
            walRecords++;
            output.emit(record.timestamp(), engine.apply(record));
        });
    }
}
