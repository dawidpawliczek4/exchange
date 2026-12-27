package com.dawidpawliczek.benchmark;

import com.dawidpawliczek.contracts.command.DepositCommand;
import com.dawidpawliczek.contracts.command.PlaceOrderCommand;
import com.dawidpawliczek.engine.application.OrderService;
import com.dawidpawliczek.engine.fact.Accepted;
import com.dawidpawliczek.engine.fact.Fact;
import com.dawidpawliczek.engine.ports.NoSnapshotStore;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.*;

@BenchmarkMode(Mode.SingleShotTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 5)
@Measurement(iterations = 10)
@Fork(
        value = 10,
        jvmArgsAppend = {"-Xms4g", "-Xmx4g", "-XX:+AlwaysPreTouch"})
@State(Scope.Benchmark)
public class ThroughputBenchmark {

    @Param({"2000000"})
    int orders;

    @Param({"memory", "file-none", "file-batch"})
    String wal;

    @Param({"500", "4096", "65536"})
    int inFlight;

    PlaceOrderCommand[] commands;
    DepositCommand[] deposits;
    Journal journal;
    OrderService orderService;
    long accepted;

    @Setup(Level.Trial)
    public void generate() {
        commands = Workload.generate(orders, 100, 42L);
        deposits = Workload.deposits();
    }

    @Setup(Level.Iteration)
    public void setUp() throws IOException, InterruptedException {
        accepted = 0;
        journal = Journal.open(wal);
        orderService = new OrderService(journal.log(), (timestamp, facts) -> count(facts), new NoSnapshotStore());
        CompletableFuture<Void> last = null;
        for (int i = 0; i < deposits.length; i++) {
            last = orderService.submit(deposits[i], i);
        }
        last.join();
        System.gc();
    }

    @TearDown(Level.Iteration)
    public void tearDown() throws IOException {
        orderService.close();
        journal.close();
        if (accepted != orders) {
            throw new IllegalStateException(accepted + " of " + orders + " orders were accepted");
        }
    }

    private void count(List<Fact> facts) {
        if (facts.getFirst() instanceof Accepted) {
            accepted++;
        }
    }

    @Benchmark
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
