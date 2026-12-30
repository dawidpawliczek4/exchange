# :benchmark

JMH harnesses for the engine: `OrderBookThroughputBenchmark` (closed-loop throughput of
the pure book), `EngineThroughputBenchmark` (the same with the ledger),
`OrderServiceThroughputBenchmark` (saturated throughput with the queue and each WAL
variant) and `OrderServiceLatencyBenchmark` (open-loop latency distribution,
HdrHistogram).

What they measure, the results so far, and how much to trust them:
[docs/benchmarking.md](../docs/benchmarking.md). Analysis-pipeline usage (CSV, plots):
[analysis/README.md](analysis/README.md).

Note: the order service harnesses need `wal.dir`, so run them from the jar; under a bare
`./gradlew :benchmark:jmh` they fail. `results/` is a committed archive; add new dated
runs, never overwrite. `figures/` is gitignored — regenerate it from `results/` with the plot
scripts in `analysis/`.
