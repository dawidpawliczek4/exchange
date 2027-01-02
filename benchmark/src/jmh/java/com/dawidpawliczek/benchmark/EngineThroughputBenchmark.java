package com.dawidpawliczek.benchmark;

import com.dawidpawliczek.contracts.command.DepositCommand;
import com.dawidpawliczek.contracts.command.PlaceOrderCommand;
import com.dawidpawliczek.engine.application.Engine;
import com.dawidpawliczek.engine.fact.Accepted;
import com.dawidpawliczek.engine.wire.DepositRecord;
import com.dawidpawliczek.engine.wire.PlaceRecord;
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
public class EngineThroughputBenchmark {

    static final int BATCH = 200_000;
    static final int SPREAD = 100;

    DepositRecord[] deposits;
    PlaceRecord[] records;
    Engine engine;
    long accepted;

    @Setup(Level.Trial)
    public void generate() {
        DepositCommand[] depositCommands = Workload.deposits();
        deposits = new DepositRecord[depositCommands.length];
        for (int i = 0; i < deposits.length; i++) {
            DepositCommand c = depositCommands[i];
            deposits[i] = new DepositRecord(c.userId(), c.clientDepositId(), c.asset(), c.quantity(), i, 0);
        }
        PlaceOrderCommand[] commands = Workload.generate(BATCH, SPREAD, 42L);
        records = new PlaceRecord[BATCH];
        for (int i = 0; i < BATCH; i++) {
            PlaceOrderCommand c = commands[i];
            records[i] = new PlaceRecord(
                    c.userId(),
                    c.clientOrderId(),
                    c.side(),
                    c.price(),
                    c.market(),
                    c.quantity(),
                    c.selfTradePrevention(),
                    deposits.length + i,
                    0);
        }
    }

    @Setup(Level.Invocation)
    public void setUp() {
        accepted = 0;
        engine = new Engine();
        for (DepositRecord deposit : deposits) {
            engine.apply(deposit);
        }
        System.gc();
    }

    @TearDown(Level.Invocation)
    public void tearDown() {
        if (accepted != BATCH) {
            throw new IllegalStateException(accepted + " of " + BATCH + " orders were accepted");
        }
    }

    @Benchmark
    @OperationsPerInvocation(BATCH)
    public void run() {
        for (PlaceRecord record : records) {
            if (engine.apply(record).getFirst() instanceof Accepted) {
                accepted++;
            }
        }
    }
}
