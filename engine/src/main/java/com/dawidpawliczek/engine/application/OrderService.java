package com.dawidpawliczek.engine.application;

import com.dawidpawliczek.contracts.Asset;
import com.dawidpawliczek.contracts.Side;
import com.dawidpawliczek.contracts.command.CancelOrderCommand;
import com.dawidpawliczek.contracts.command.DepositCommand;
import com.dawidpawliczek.contracts.command.OrderCommand;
import com.dawidpawliczek.contracts.command.PlaceOrderCommand;
import com.dawidpawliczek.engine.domain.Ledger;
import com.dawidpawliczek.engine.domain.Order;
import com.dawidpawliczek.engine.domain.OrderBook;
import com.dawidpawliczek.engine.domain.TouchedBalances;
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
import com.dawidpawliczek.engine.ports.CommandLog;
import com.dawidpawliczek.engine.ports.EngineOutput;
import com.dawidpawliczek.engine.wire.CancelRecord;
import com.dawidpawliczek.engine.wire.DepositRecord;
import com.dawidpawliczek.engine.wire.PlaceRecord;
import com.dawidpawliczek.engine.wire.WalCodec;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

record Job(OrderCommand cmd, long sourceOffset, CompletableFuture<Void> result) {}

public final class OrderService {

    private final OrderBook orderBook = new OrderBook(); // single-writer
    private final Ledger ledger = new Ledger();
    private final AtomicLong counter = new AtomicLong(0);
    private final CommandLog commandLog;
    private final EngineOutput output;
    private final LongSupplier clock;

    private final BlockingQueue<Job> queue = new ArrayBlockingQueue<>(1 << 16);
    private final Thread writerThread;
    private volatile boolean running = true;
    private volatile long sourceWatermark = -1;

    private record Staged(Job job, Order order, long timestamp) {}

    public static final class EngineOverloadedException extends RuntimeException {
        public EngineOverloadedException() {
            super();
        }
    }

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

    public CompletableFuture<Void> submit(OrderCommand cmd, long sourceOffset) throws InterruptedException {
        if (!running) return CompletableFuture.failedFuture(new IllegalStateException("engine stopped"));
        CompletableFuture<Void> box = new CompletableFuture<>();
        queue.put(new Job(cmd, sourceOffset, box));
        return box;
    }

    public CompletableFuture<Void> submitOffer(OrderCommand cmd, long sourceOffset) throws InterruptedException {
        if (!running) return CompletableFuture.failedFuture(new IllegalStateException("engine stopped"));
        CompletableFuture<Void> box = new CompletableFuture<>();
        if (!queue.offer(new Job(cmd, sourceOffset, box))) {
            return CompletableFuture.failedFuture(new EngineOverloadedException());
        }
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
                batch.add(queue.take());
                queue.drainTo(batch);

                processBatch(batch);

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
            switch (job.cmd()) {
                case CancelOrderCommand c -> {
                    commandLog.append(
                            WalCodec.encodeCancel(c.clientOrderId(), c.userId(), job.sourceOffset(), timestamp));
                    staged.add(new Staged(job, null, timestamp));
                }
                case PlaceOrderCommand c -> {
                    Order order = new Order(
                            counter.getAndIncrement(),
                            c.userId(),
                            c.clientOrderId(),
                            c.side(),
                            c.price(),
                            c.market(),
                            c.quantity());
                    commandLog.append(WalCodec.encode(order, job.sourceOffset(), timestamp));
                    staged.add(new Staged(job, order, timestamp));
                }
                case DepositCommand c -> {
                    commandLog.append(
                            WalCodec.encodeDeposit(c.userId(), c.asset(), c.quantity(), job.sourceOffset(), timestamp));
                    staged.add(new Staged(job, null, timestamp));
                }
            }
            maxOffset = job.sourceOffset();
        }

        commandLog.sync();
        sourceWatermark = maxOffset;

        for (Staged s : staged) {
            List<Fact> facts =
                    switch (s.job().cmd()) {
                        case CancelOrderCommand c -> applyCancel(c.clientOrderId(), c.userId());
                        case PlaceOrderCommand _ -> applyPlace(s.order());
                        case DepositCommand c -> applyDeposit(c.userId(), c.asset(), c.quantity());
                    };

            output.emit(s.timestamp(), facts);
            s.job().result().complete(null);
        }
    }

    private List<Fact> applyPlace(Order order) {
        if (isInvalid(order)) {
            return rejected(order, RejectReason.INVALID_ORDER);
        }
        if (orderBook.isOpen(order.userId(), order.clientOrderId())) {
            return rejected(order, RejectReason.DUPLICATE_CLIENT_ORDER_ID);
        }
        var touched = new TouchedBalances();
        boolean reserved;
        if (order.side() == Side.BUY) {
            long cost = order.isMarket()
                    ? orderBook.calculateMarketOrderValue(order.quantity())
                    : order.price() * order.quantity();
            reserved = cost >= 0 && ledger.reserveCash(order.userId(), cost, touched);
        } else {
            reserved = ledger.reserveAsset(order.userId(), order.quantity(), touched);
        }
        if (!reserved) {
            return rejected(order, RejectReason.NSF);
        }
        List<Fact> facts = new ArrayList<>();
        facts.add(new Accepted(
                order.id(),
                order.userId(),
                order.clientOrderId(),
                order.side(),
                order.price(),
                order.isMarket(),
                order.quantity()));

        for (Fact fact : orderBook.submit(order)) {
            facts.add(fact);
            switch (fact) {
                case Matched match -> {
                    long buyerId = order.side() == Side.BUY ? match.takerUserId() : match.makerUserId();
                    long sellerId = order.side() == Side.BUY ? match.makerUserId() : match.takerUserId();
                    ledger.settle(buyerId, sellerId, match.price(), match.quantity(), touched);
                    if (order.side() == Side.BUY && !order.isMarket() && order.price() > match.price()) {
                        ledger.releaseCash(order.userId(), (order.price() - match.price()) * match.quantity(), touched);
                    }
                }
                case Expired expired
                when expired.side() == Side.SELL ->
                    ledger.releaseAsset(expired.userId(), expired.remainingQuantity(), touched);
                default -> {}
            }
        }
        return withBalances(facts, touched);
    }

    private static boolean isInvalid(Order order) {
        if (order.quantity() <= 0) return true;
        if (order.isMarket()) return false;
        return order.price() <= 0 || limitCost(order.price(), order.quantity()) < 0;
    }

    private List<Fact> withBalances(List<Fact> facts, TouchedBalances touched) {
        for (var t : touched.list()) {
            facts.add(new BalanceChanged(t.userId(), t.asset(), ledger.balanceOf(t.userId(), t.asset())));
        }
        return facts;
    }

    private List<Fact> rejected(Order order, RejectReason reason) {
        return List.of(new Rejected(order.userId(), order.clientOrderId(), reason));
    }

    private List<Fact> applyCancel(long clientOrderId, long userId) {
        Order cancelled = orderBook.cancel(userId, clientOrderId);
        if (cancelled == null) {
            return List.of(new CancelFailed(userId, clientOrderId));
        }
        var touched = new TouchedBalances();
        if (cancelled.side() == Side.BUY) {
            ledger.releaseCash(cancelled.userId(), cancelled.price() * cancelled.quantity(), touched);
        } else {
            ledger.releaseAsset(cancelled.userId(), cancelled.quantity(), touched);
        }
        List<Fact> facts = new ArrayList<>();
        facts.add(new Cancelled(
                cancelled.id(),
                cancelled.userId(),
                cancelled.clientOrderId(),
                cancelled.side(),
                cancelled.price(),
                cancelled.quantity()));
        return withBalances(facts, touched);
    }

    private List<Fact> applyDeposit(long userId, Asset asset, long quantity) {
        var touched = new TouchedBalances();
        if (!ledger.deposit(userId, asset, quantity, touched)) {
            return List.of(new DepositFailed(userId, asset, quantity));
        }
        List<Fact> facts = new ArrayList<>();
        facts.add(new Deposited(userId, asset, quantity));
        return withBalances(facts, touched);
    }

    private static long limitCost(long price, long quantity) {
        try {
            return Math.multiplyExact(price, quantity);
        } catch (ArithmeticException e) {
            return -1;
        }
    }

    Ledger ledger() {
        return ledger;
    }

    private void recover() {
        commandLog.replay(payload -> {
            var record = WalCodec.decode(payload);
            List<Fact> facts =
                    switch (record) {
                        case PlaceRecord r -> {
                            counter.set(r.order().id() + 1);
                            yield applyPlace(r.order());
                        }
                        case CancelRecord r -> applyCancel(r.clientOrderId(), r.userId());
                        case DepositRecord r -> applyDeposit(r.userId(), r.asset(), r.quantity());
                    };
            sourceWatermark = Math.max(sourceWatermark, record.sourceOffset());
            output.emit(record.timestamp(), facts);
        });
    }
}
