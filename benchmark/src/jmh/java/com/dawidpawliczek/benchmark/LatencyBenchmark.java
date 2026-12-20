package com.dawidpawliczek.benchmark;

import com.dawidpawliczek.contracts.command.PlaceOrderCommand;
import com.dawidpawliczek.engine.application.OrderService;
import com.dawidpawliczek.engine.ports.CommandLog;
import com.dawidpawliczek.engine.ports.NoSnapshotStore;
import com.dawidpawliczek.matching.adapter.FileCommandSegmentedLog;
import com.dawidpawliczek.matching.adapter.SyncMode;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Comparator;
import java.util.concurrent.CompletableFuture;
import org.HdrHistogram.ConcurrentHistogram;
import org.HdrHistogram.Histogram;
import org.HdrHistogram.HistogramLogWriter;
import org.openjdk.jmh.annotations.*;
import org.openjdk.jmh.infra.IterationParams;
import org.openjdk.jmh.runner.IterationType;

@BenchmarkMode(Mode.SingleShotTime)
@Fork(10)
@Measurement(iterations = 5)
@Warmup(iterations = 3)
@State(Scope.Benchmark)
public class LatencyBenchmark {

    private static final Path RESULTS_DIR =
            Paths.get(System.getProperty("results.dir", "results")).toAbsolutePath();

    private static final Path WAL_DIR = Paths.get(System.getProperty("wal.dir", System.getProperty("java.io.tmpdir")))
            .toAbsolutePath();

    private static final long SEGMENT_BYTES = 64L * 1024 * 1024;

    static final long EXECUTION_TIME_NS = 5_000_000_000L;

    @Param({"10000000", "1000000", "100000", "10000"})
    long periodNs;

    @Param({"memory", "file-none", "file-batch", "file-record"})
    String wal;

    Path journalDir;

    int iterationNo = 0;
    OrderService orderService;
    Histogram histogram;
    PlaceOrderCommand[] cmds;
    long iterationStartMillis;

    @Setup(Level.Iteration)
    public void setUp() throws IOException {
        CommandLog commandLog = openCommandLog();
        orderService = new OrderService(commandLog, (timestamp, facts) -> {}, new NoSnapshotStore());
        histogram = new ConcurrentHistogram(3);
        cmds = Workload.generate((int) (EXECUTION_TIME_NS / periodNs), 100, 42L);
        iterationStartMillis = System.currentTimeMillis();

        iterationNo++;
    }

    @TearDown(Level.Iteration)
    public void tearDown(IterationParams iterationParams) throws IOException {
        orderService.close();
        deleteJournal();

        if (iterationParams.getType() == IterationType.WARMUP) {
            return;
        }

        Files.createDirectories(RESULTS_DIR);
        Path file = RESULTS_DIR.resolve(String.format(
                "latency-%s-p%d-f%d-i%02d.hlog",
                wal, periodNs, ProcessHandle.current().pid(), iterationNo));
        try (PrintStream out = new PrintStream(Files.newOutputStream(file), false, StandardCharsets.UTF_8)) {
            HistogramLogWriter writer = new HistogramLogWriter(out);
            writer.outputLogFormatVersion();
            writer.outputStartTime(iterationStartMillis);
            writer.outputLegend();
            histogram.setStartTimeStamp(iterationStartMillis);
            histogram.setEndTimeStamp(System.currentTimeMillis());
            writer.outputIntervalHistogram(histogram);
        }
    }

    private CommandLog openCommandLog() throws IOException {
        if (wal.equals("memory")) {
            journalDir = null;
            return new InMemoryCommandLog();
        }
        Files.createDirectories(WAL_DIR);
        journalDir = Files.createTempDirectory(WAL_DIR, "latency-journal");
        return switch (wal) {
            case "file-none" -> new FileCommandSegmentedLog(journalDir, SEGMENT_BYTES, SyncMode.NONE);
            case "file-batch" -> new FileCommandSegmentedLog(journalDir, SEGMENT_BYTES, SyncMode.BATCH);
            case "file-record" -> new FileCommandSegmentedLog(journalDir, SEGMENT_BYTES, SyncMode.RECORD);
            default -> throw new IllegalArgumentException("unknown wal variant: " + wal);
        };
    }

    private void deleteJournal() throws IOException {
        if (journalDir == null) {
            return;
        }
        try (var paths = Files.walk(journalDir)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    @Benchmark
    public void run() throws InterruptedException {

        var ticks = (int) (EXECUTION_TIME_NS / periodNs);
        CompletableFuture<?>[] futures = new CompletableFuture<?>[ticks];

        long t0 = System.nanoTime();
        for (int i = 0; i < ticks; i++) {
            long intendedStart = t0 + i * periodNs;
            while (System.nanoTime() < intendedStart) {
                Thread.onSpinWait();
            }
            futures[i] = orderService
                    .submit(cmds[i], i)
                    .whenComplete((events, ex) -> histogram.recordValue(System.nanoTime() - intendedStart));
        }

        CompletableFuture.allOf(futures).join();
    }
}
