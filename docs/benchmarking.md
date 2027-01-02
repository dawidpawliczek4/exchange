# Benchmarking

State as of 2026-09-27. All numbers so far are exploratory, taken on a laptop. The
pipeline that turns raw JMH output into archived CSV and figures, and its traps, is in
the [analysis README](../benchmark/analysis/README.md).

**The results archive is the provenance trail for thesis numbers: never delete it and
never overwrite a dated run; add a new one.** Figures are regenerated from the archive on
demand and are not committed. The plotting toolchain is pinned exactly, so the figures
stay reproducible.

## Harnesses

| Harness                           | Question                                            | Level                                       | JMH mode                    |
|-----------------------------------|-----------------------------------------------------|---------------------------------------------|-----------------------------|
| `OrderBookThroughputBenchmark`    | what one book operation costs                       | the pure order book, no I/O                 | throughput, closed loop     |
| `OrderServiceLatencyBenchmark`    | latency distribution at a given arrival rate        | engine with queue, WAL in memory            | single shot, lifecycle only |
| `OrderServiceLatencyBenchmark`    | what durability adds                                | engine with queue, WAL on disk              | single shot, lifecycle only |
| `EngineThroughputBenchmark`       | what the ledger costs                               | the pure engine core, no I/O                | throughput, closed loop     |
| `OrderServiceThroughputBenchmark` | the most orders the engine sustains per WAL variant | engine with queue, WAL in memory or on disk | throughput, closed loop     |

| Setting         | Book harness                               | Latency harness                              | Throughput harness                                               |
|-----------------|--------------------------------------------|----------------------------------------------|------------------------------------------------------------------|
| Forks           | 10                                         | 10                                           | 10                                                               |
| Warmup          | 5 iterations of 1 s                        | 3 iterations                                 | 5 iterations of 1 s                                              |
| Measurement     | 10 iterations of 1 s                       | 5 iterations of 5 s                          | 10 iterations of 1 s                                             |
| Heap            | 4 GB, fixed and pre-touched                | 4 GB, fixed and pre-touched                  | 4 GB, fixed and pre-touched                                      |
| Work per unit   | 200 000 orders per invocation              | 5 s of arrivals per iteration                | 200 000 orders per invocation; 20 000 when each record is synced |
| Parameter       | spread 10, 100, 1000, 10 000               | arrival rate 100/s, 1k/s, 10k/s, 100k/s      | WAL variant; 500, 4096, 65 536 orders in flight                  |
| WAL             | none                                       | memory; disk synced per batch, record, never | memory; disk synced per batch, record, never                     |
| State           | fresh book per invocation, after a full GC | fresh engine and WAL per iteration           | fresh engine and WAL per invocation, after a full GC             |
| Workload spread | the parameter                              | 100                                          | 100                                                              |

Archived runs up to September 2026 used the JVM default heap in the latency harness. The
book harness then had 50 000 orders per invocation, 10 warmup and 20 measured iterations,
and a 2 GB heap.

The workload is deterministic with seed 42. It holds limit orders only, priced uniformly
within the spread around 10 000. Sides are a fair coin and quantities run from 1 to 10.
The latency harness first deposits both assets for each of its 100 users, outside the
measured part, so the ledger covers every order. It counts the engine's facts and fails
an iteration in which any order was not accepted.

The throughput harness submits a batch of orders as fast as it can, waits for all of them
and takes the next batch, as the matching service does. The batch size is the in-flight
limit. The smallest matches the default Kafka poll and the largest fills the queue. The
clock stops at the last completion, and the score is orders per second. It fails an
invocation in which any order was not accepted. The engine harness has the same settings,
but applies the orders on one thread and has no WAL. At spread 100 the book harness runs
the same orders as the other two.

The latency harness is an open loop with intended start times. The generator fires on a
fixed schedule whether or not the engine keeps up. Latency runs from the intended start to
completion, so a hiccup charges every order queued behind it, as a client would see it.
This keeps the measurement free of coordinated omission, in Tene's sense. JMH supplies
only warmup, forks and parameters; its own score is ignored. Each measured iteration
writes one HdrHistogram log, and plotting merges them by exact histogram addition.

## Book width

Run `2026-07-31_spread-sweep`, Apple M4 Pro, macOS, JDK 25, JMH 1.37.

| Spread | Price levels | ops/s              | ns/op | vs spread 10 |
|--------|--------------|--------------------|-------|--------------|
| 10     | 21           | 20 598 935 ± 1.03% | 48.5  | 100%         |
| 100    | 201          | 15 953 861 ± 1.53% | 62.7  | 77%          |
| 1000   | 2 001        | 12 053 757 ± 0.38% | 83.0  | 59%          |
| 10 000 | 20 001       | 9 353 060 ± 0.51%  | 106.9 | 45%          |

A book 1000 times wider costs 2.2 times more per operation, consistent with logarithmic
price levels. The cost per doubling of levels still grows, from 4.3 to 6.1 to 7.2 ns/op.
The curve is therefore convex on a log scale.

This run does not separate the candidate causes. A wider tree has worse cache locality. A
wide book matches almost nothing, so every fresh book discards about 50 000 live orders
to the GC. The wider the book, the fewer matches and the more insertions. A GC profile and
a match counter would separate them.

These numbers predate the open-order index. The book is now about 23 ns/op slower, see
[the index run](#open-order-index-and-dropped-monitor).

## Latency against arrival rate

Run `2026-08-27_latency-mac`, Apple M4 Pro, 3 forks of 5 iterations. The run predates
the ledger: it measured matching without settlement and does not compare with later runs.

| Arrival rate | Samples | p50     | p99   | p99.9   | Max     |
|--------------|---------|---------|-------|---------|---------|
| 100/s        | 7.5k    | 39.5 µs | 87 µs | 949 µs  | 3.2 ms  |
| 1k/s         | 75k     | 9.8 µs  | 37 µs | 1.17 ms | 9.9 ms  |
| 10k/s        | 750k    | 7.5 µs  | 27 µs | 1.12 ms | 14.5 ms |
| 100k/s       | 7.5M    | 6.3 µs  | 34 µs | 8.1 ms  | 14.5 ms |

The median falls with load. On a sparse stream every order pays the full wake-up of the
writer thread, about 30 to 40 µs. On a dense stream the thread stays hot and one drained
batch shares the handoff.

At 100k/s the tail breaks past p99 and jumps to about 8 ms. A GC or scheduler hiccup
builds a backlog that later orders inherit. A closed loop hides this; the open loop exists
to show it. Lower rates reach similar maxima, but rarely, so they diverge only past p99.

## Open-order index and dropped monitor

Run `2026-09-27_orderbook-unsync`, same machine and configuration as the book-width run,
on mains power. It is one back-to-back pair of sweeps. The planned second pair was
aborted, so repeatability is unchecked.

| Commit    | State of the order book                                   |
|-----------|-----------------------------------------------------------|
| `ead71a4` | July run, before the open-order index                     |
| `d2efa61` | before: open-order index added, every method synchronized |
| `d884f28` | after: synchronization removed                            |

| Spread | July ns/op | Before ns/op | After ns/op  | July to before | Before to after |
|--------|------------|--------------|--------------|----------------|-----------------|
| 10     | 48.5       | 71.6 ± 0.7%  | 67.2 ± 0.3%  | +23.1          | −4.4, −6.2%     |
| 100    | 62.7       | 86.0 ± 0.4%  | 82.1 ± 0.3%  | +23.3          | −3.8, −4.5%     |
| 1000   | 83.0       | 106.2 ± 1.6% | 100.1 ± 1.1% | +23.2          | −6.1, −5.8%     |
| 10 000 | 106.9      | 122.5 ± 1.6% | 120.6 ± 1.3% | +15.6          | −1.9, −1.5%     |

The book got about 23 ns/op slower since July, and the prime suspect is the open-order
index. Every resting order now allocates a key and enters a hash map, and every full maker
fill removes one. The delta is flat across spreads 10 to 1000, the shape of a fixed
per-order cost. The monitor was already there in July, so it is not the cause.

The suspicion is not proven. The order also gained a client order id field, and the
per-event clock call went away. At spread 10 the delta is near 48%, far outside the
laptop's 10% between runs. Why spread 10 000 shows a smaller delta is unknown. An A/B run
without the index would confirm it.

Dropping the redundant monitor saves 2 to 6 ns/op, 1.5 to 6%. Every point is faster, and
the intervals are disjoint up to spread 1000. That fits one uncontended CAS per call,
since biased locking is gone from the JDK. The direction is credible; the magnitude is at
the edge of what one pair resolves.

## Credibility

The numbers are credible as exploratory results and not yet as thesis numbers. The final
campaign runs on a desktop Linux machine with fixed clocks, after code freeze.

| Holds                                                                   | Undermines                                                                |
|-------------------------------------------------------------------------|---------------------------------------------------------------------------|
| 10 forks, measured to be necessary                                      | a laptop: about 10% between runs against about 1% confidence intervals    |
| deterministic workload, fixed pre-touched heap, warmup before measuring | the July run came from a dirty tree, so git history cannot reproduce it   |
| 200 samples per book point                                              | a uniform price distribution, where real books have power-law tails       |
| every archived CSV carries commit, JDK, flags and machine               | the latency harness writes its WAL to memory, so durability costs nothing |

The laptop's spread is thermal throttling. The same configuration at spread 10 gave 22.86M
ops/s in a short run and 20.60M in a 20-minute sweep. The power-law tails follow Bouchaud
et al. 2002. The log-shaped degradation should survive a realistic workload; the absolute
numbers may not.

Two methodological findings come from these runs and feed the methodology chapter. With
one fork, two identical runs differed by 3.4% while each reported ±1.7%. The error
estimate itself moved fourfold, and ten forks brought it to at most 1.5% and kept it there.
A confidence interval describes precision within a run and says nothing about
repeatability between runs. Two independent full runs therefore come before any cited
number.

## Backlog

- [ ] Restrict a bare JMH run to the book harness; the order service harnesses fail there without a journal directory
- [ ] GC profile and a match counter, to decompose the convexity of the book-width run
- [ ] A sampling-mode benchmark for micro-level percentiles
- [ ] Gaussian price generator with sigma as a parameter, generated once per trial
- [ ] Pre-fill the book to a given depth before measuring
- [x] Latency harness on the file WAL: group fsync, per-record fsync and none, the layered engine measurement of the [thesis plan](thesis-plan.md#f-measurements)
- [ ] A/B of the book harness without the open-order index; if it explains the 23 ns/op, try a primitive-keyed map
- [ ] Second before and after pair for the dropped monitor
- [ ] Re-run every sweep on the measurement machine after code freeze
- [ ] Validate the workload against LOBSTER data
