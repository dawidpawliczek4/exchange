package com.dawidpawliczek.benchmark;

import com.dawidpawliczek.contracts.command.DepositCommand;
import com.dawidpawliczek.contracts.command.PlaceOrderCommand;
import com.dawidpawliczek.engine.application.Engine;
import com.dawidpawliczek.engine.fact.Accepted;
import com.dawidpawliczek.engine.wire.DepositRecord;
import com.dawidpawliczek.engine.wire.PlaceRecord;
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
public class EngineThroughputBenchmark {

    @Param({"2000000"})
    int orders;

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
        PlaceOrderCommand[] commands = Workload.generate(orders, 100, 42L);
        records = new PlaceRecord[orders];
        for (int i = 0; i < orders; i++) {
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

    @Setup(Level.Iteration)
    public void setUp() {
        accepted = 0;
        engine = new Engine();
        for (DepositRecord deposit : deposits) {
            engine.apply(deposit);
        }
        System.gc();
    }

    @TearDown(Level.Iteration)
    public void tearDown() {
        if (accepted != orders) {
            throw new IllegalStateException(accepted + " of " + orders + " orders were accepted");
        }
    }

    @Benchmark
    public void run() {
        for (PlaceRecord record : records) {
            if (engine.apply(record).getFirst() instanceof Accepted) {
                accepted++;
            }
        }
    }
}
