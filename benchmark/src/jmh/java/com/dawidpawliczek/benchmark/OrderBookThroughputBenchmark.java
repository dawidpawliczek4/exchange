package com.dawidpawliczek.benchmark;

import com.dawidpawliczek.contracts.command.PlaceOrderCommand;
import com.dawidpawliczek.engine.domain.Order;
import com.dawidpawliczek.engine.domain.OrderBook;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.*;
import org.openjdk.jmh.infra.Blackhole;

@BenchmarkMode({Mode.Throughput})
@OutputTimeUnit(TimeUnit.SECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 10, time = 1)
@Fork(
        value = 10,
        jvmArgsAppend = {"-Xms4g", "-Xmx4g", "-XX:+AlwaysPreTouch"})
@State(Scope.Thread)
public class OrderBookThroughputBenchmark {

    static final int BATCH = 200_000;

    private PlaceOrderCommand[] workload;
    private OrderBook book;
    private long idSeq;

    @Param({"10", "100", "1000", "10000"})
    int spread;

    @Setup(Level.Trial)
    public void generate() {
        workload = Workload.generate(BATCH, spread, 42L);
    }

    @Setup(Level.Invocation)
    public void setUp() {
        book = new OrderBook();
        idSeq = 0;
        System.gc();
    }

    @Benchmark
    @OperationsPerInvocation(BATCH)
    public void run(Blackhole bh) {
        for (PlaceOrderCommand c : workload) {
            Order order =
                    new Order(idSeq++, c.userId(), c.clientOrderId(), c.side(), c.price(), c.market(), c.quantity());
            bh.consume(book.submit(order, c.selfTradePrevention()));
        }
    }
}
