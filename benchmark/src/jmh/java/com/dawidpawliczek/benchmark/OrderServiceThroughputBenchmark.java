package com.dawidpawliczek.benchmark;

import com.dawidpawliczek.contracts.command.DepositCommand;
import com.dawidpawliczek.contracts.command.PlaceOrderCommand;
import com.dawidpawliczek.engine.application.OrderService;
import com.dawidpawliczek.engine.fact.Accepted;
import com.dawidpawliczek.engine.ports.NoSnapshotStore;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.*;

@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 10, time = 1)
@Fork(
        value = 10,
        jvmArgsAppend = {"-Xms4g", "-Xmx4g", "-XX:+AlwaysPreTouch"})
@State(Scope.Thread)
public class OrderServiceThroughputBenchmark {

    static final int BATCH = 200_000;

    static final int SPREAD = 100;

    PlaceOrderCommand[] commands;
    DepositCommand[] deposits;
    Journal journal;
    OrderService orderService;
    long accepted;

    @Param
    Journal.Wal wal;

    @Param({"500", "4096", "65536"})
    int inFlight;

    @Setup(Level.Trial)
    public void generate() {
        commands = Workload.generate(BATCH, SPREAD, 42L);
        deposits = Workload.deposits();
    }

    @Setup(Level.Invocation)
    public void setUp() throws IOException, InterruptedException {
        accepted = 0;
        journal = Journal.open(wal);
        orderService = new OrderService(
                journal.log(),
                (_, facts) -> {
                    if (facts.getFirst() instanceof Accepted) {
                        accepted++;
                    }
                },
                new NoSnapshotStore());
        CompletableFuture<Void> last = null;
        for (int i = 0; i < deposits.length; i++) {
            last = orderService.submit(deposits[i], i);
        }
        last.join();
        System.gc();
    }

    @TearDown(Level.Invocation)
    public void tearDown() throws IOException {
        orderService.close();
        journal.close();
        if (accepted != BATCH) {
            throw new IllegalStateException(accepted + " of " + BATCH + " orders were accepted");
        }
    }

    @Benchmark
    @OperationsPerInvocation(BATCH)
    public void run() throws InterruptedException {
        int firstOffset = deposits.length;
        CompletableFuture<Void> last = null;
        for (int i = 0; i < commands.length; i++) {
            last = orderService.submit(commands[i], firstOffset + i);
            if ((i + 1) % inFlight == 0) {
                last.join();
            }
        }
        last.join();
    }
}
