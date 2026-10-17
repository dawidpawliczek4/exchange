# Engineering thesis plan — the exchange as a database (JVM + C++)

> Source of truth for project direction. When planning any change to this repo, check the
> scope layers (§4), the cut order (§5), and the "further work — do NOT build" list
> before proposing new scope. Update this document as decisions change.
> (Translated from the Polish original, `plan_inzynierka.md` rev. 3; the thesis itself is
> written in Polish.)

As of: 26 September 2026 · **Revision 3** (supersedes rev. 2 of 17/24.09, which itself
replaced the 27.08 plan with LLM traders and a perpetual). Defense: February 2027 ·
Submission: ~January 2027 · Time budget: 240–440 h

---

## 1. Topic

**Working title (PL):** Giełda jako baza danych — platforma symulacji rynku z
deterministycznym rdzeniem transakcyjnym i własnym silnikiem składowania danych rynkowych

**(EN):** The exchange as a database — a market-simulation platform with a deterministic
transactional core and a custom storage engine for market data

**One-sentence summary:**
> A spot-market simulation platform with a crowd of algorithmic agents and a real-time
> UI, whose transactional layer (matching + double-entry ledger + WAL with checkpoints)
> is a deterministic state machine with crash-safety demonstrated by deterministic
> simulation testing, and whose trade tape lands in a custom C++ storage engine (pages,
> buffer pool, B+ tree, its own WAL and recovery) compared against TimescaleDB on the
> same queries.

**Thesis type per II UWr guidelines:** "a program and/or an IT system" (requires: a
working installation, comparison with other solutions, use cases, user and programmer
documentation). **Thesis language:** advisor's call.

**Narrative:** the repo already is a small database (log, state machine, replay,
ledger). The thesis (a) closes it as a product — a user deposits, places, sees the book
and their balance, and the system survives `kill -9`; (b) adds what a database cannot
lack — a checkpoint instead of replay-from-zero, and a proof of recovery correctness by
fault simulation; (c) adds the layer the database world treats as the core of the field
— pages, buffer pool, on-disk index — and measures it honestly against a real database.
Each language sits where its ecosystem and my coursework lead: JVM = platform and
transactional core, C++ = storage engine (the CMU 15-445 projects are literally this
syllabus).

**Dropped relative to rev. 2 (17/24.09) and why:**
- **Second native core (Rust/C++) with golden replay and a JVM-vs-native comparison**
  (rev. 2 R5–R9, R12) — cut. The "managed vs native" axis was a second axis next to
  "the exchange as a database"; two axes do not fit 240–440 h, and it is the storage
  engine, not a second core, that leads towards database internals and 15-445. The core
  spec survives in short form (the `Engine` boundary + layouts) as programmer
  documentation, not as an equivalence protocol.
- **Full crowd (MM/momentum/noise per RMSC03)** — demoted to extras; ZI suffices for
  the minimum. A market maker returns if time remains after the 20.12 gate.
- **Engine switch in the demo** — goes with the second core; replaced by checkpoint +
  recovery with a measured recovery time.
- **Rust WAL extras** (R12) — went with the Rust core.

**Added:**
- **Closing the user loop** (R17): the repo state on 26.09 showed the JVM platform was
  not "closed" as rev. 2 recorded — a registered user has zero balance and no way to
  deposit, the frontend is a chart only, cancels are impossible (no `OrderAccepted`),
  and the public feed cannot rebuild a book.
- **Engine checkpointing** (R18): recovery is currently O(whole journal); snapshot + log
  tail is a classic database topic and a cheap figure.

**Budget honesty:** rev. 3 is lighter than rev. 2 (one native component instead of
two), so the upper range of the schedule (§6) fits the budget without cuts. Safeguards
unchanged: the tape-store minimal viable defined up front + gates + cut order (§5).

---

## 2. Context

### System state (26.09)
- LOB engine (price-time) + **double-entry ledger done** (implicit reservations,
  deterministic NSF), single-writer, WAL-before-match with group commit, Kafka offsets in
  the WAL, recovery with per-stream watermarks, byte-identical republish (timestamps in
  WAL records, injectable clock).
- **User loop open:** L8 closed by a user deposit endpoint in the gateway,
  `events.account` has no consumer, the frontend is a candlestick chart (Vue +
  lightweight-charts) with no book/order form/balances/orders, `OrderAccepted` is done
  (with `clientOrderId`, ADR-0008) but has no consumer yet,
  the public feed is now an anonymous L3 stream on `events.market` (trades by order id,
  `OrderAdded`, `OrderDeleted` — ADR-0010) from which a book can be rebuilt, but no
  gateway projection consumes it yet; the engine emits domain facts and the
  matching-service projects them onto the wire (ADR-0009). `just demo`
  and the README quick-start deposit through it before placing.
- Crowd: ZI (random), seeded, on virtual threads, deposits via a raw producer.
- Measurement apparatus: `OrderBookBenchmark` (closed-loop, 9–20M ops/s) +
  `LatencyBenchmark` (open-loop, intended-start-time, HdrHistogram, `.hlog`) + Python
  analysis pipeline; archive in `benchmark/results/`.
- Tests: engine/ledger/codec units, `MatchingRunner` integration (deposit, NSF, republish
  after a simulated crash), e2e on Testcontainers. Gaps per `testing.md`: no golden
  bytes for codecs, no property tests, `submitOffer` unwired and untested.
- `rust-core/` — an uncommitted seed of a Rust WAL codec; out of thesis scope after
  rev. 3 (the Rust course and leetcode live separately).
- Winter semester: **Rust course + C++ course (ECTS) + DB seminar**; CMU 15-445 in
  parallel (C++ projects: buffer pool, B+ tree).

### Flow (target)
```text
bot crowd / HTTP gateway (deposit endpoint)
        → Kafka (commands)
        → matching-service [Ledger → MatchingEngine, single-writer, WAL + checkpoint]   ← JVM
        → Kafka (events.market: anonymous L3 — trades + added + deleted; events.account: accepted/rejected/balance)
        → gateway: projections (L2 book, per-user account) → REST + WebSocket → frontend
        ↘ tape-store (C++): consumer of events.market → pages/buffer pool/B+ tree (ts,seq) → range queries [→ candles]
```

---

## 3. Decisions (revision 3)

Numbering R1–R16 from rev. 2 is kept; struck decisions are marked. New from R17.

| #       | Decision                                                                                           | Resolution                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                      | Rationale                                                                                                                                                                                                |
|---------|----------------------------------------------------------------------------------------------------|---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| R1      | LLM                                                                                                | Cut entirely                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                    | No interest = no energy                                                                                                                                                                                  |
| R2      | Perpetual                                                                                          | Cut; spot only                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  | Without LLMs it serves nothing                                                                                                                                                                           |
| R3      | Manipulation / Scala                                                                               | Cut                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                             | The DB direction does not need them                                                                                                                                                                      |
| R4      | Contribution                                                                                       | "The exchange as a database": closed spot platform + deterministic core with checkpoints and DST + custom tape storage engine vs TimescaleDB                                                                                                                                                                                                                                                                                                                                                                                    | One axis instead of two; the Timescale comparison satisfies the thesis-type requirement; each language on its own layer                                                                                  |
| R5–R9   | Second native core, equivalence spec, golden replay, layered JVM-vs-native measurement, third core | **Struck** (rev. 3)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                             | A second axis; the storage engine leads closer to DB than a core copy. Recorded under "further work"                                                                                                     |
| R10     | C++ = tape-store                                                                                   | **Promoted to a core deliverable. Minimal viable (gate 15.01):** fixed-size slotted pages + buffer pool (LRU/clock) + B+ tree on `(ts, seq)` with insert + range scan (no delete/merge/MVCC/concurrency) + own redo-only WAL with recovery + consumer of `events.market` + range query; one writer thread. **Past the gate:** candle operator with exact agreement vs `candles_5s` (prices are longs) + comparison with TimescaleDB on the same queries. Fresh code, 15-445-inspired, no BusTub scaffold                        | The layer the DB world treats as the core of the field; the C++ course / 15-445 lead exactly there; the minimum is fixed up front so it does not sprawl                                                  |
| R11     | DST                                                                                                | **Minimal version mandatory:** simulated `CommandLog` + sinks, injected faults (crash before/after `sync`, after flush, torn write of the last frame, lying fsync), after each: recovery + state compared with a model + invariant assertions (conservation per asset: Σ balances + Σ (remaining × limit) over the book = Σ deposits; the book as the reservation registry). Coupled with jqwik. Extension optional                                                                                                             | Recovery is the strongest thing in the repo and one scenario tests it; the deterministic core makes DST cheap (300–500 lines); FoundationDB/TigerBeetle as context                                       |
| R12     | Rust WAL extras                                                                                    | **Struck**                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                      | Went with the Rust core                                                                                                                                                                                  |
| R13     | Crowd                                                                                              | **ZI suffices for the minimum.** MM (simplified Avellaneda–Stoikov) as an extra after the 20.12 gate, needs `OrderAccepted`; stylized facts = 2 figures, extra                                                                                                                                                                                                                                                                                                                                                                  | The crowd provides workload and a live chart; ABIDES-grade realism is not the thesis axis                                                                                                                |
| R14     | Frontend / demo                                                                                    | Close the user loop (R17); demo: live market + **kill -9 matching-service and recovery from checkpoint in front of the committee** (counter: journal records vs recovery time) + candles from the tape-store + bars tape-store vs Timescale                                                                                                                                                                                                                                                                                     | Live recovery > a table; the engine switch went with R5                                                                                                                                                  |
| R15     | Threats to validity                                                                                | Explicit chapter: immaturity of the tape-store vs a mature database (class difference: single-purpose engine vs full DB), skill asymmetry (years of JVM vs months of C++), one machine, documented compiler flags                                                                                                                                                                                                                                                                                                               | A named limitation = maturity                                                                                                                                                                            |
| R16     | Thesis language                                                                                    | Whatever suits the advisor                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                      | Relationship > preference                                                                                                                                                                                |
| **R17** | **Closing the user loop**                                                                          | Contract: `OrderAccepted(userId, orderId)` and `BalanceChanged(userId, asset, balance)` on `events.account`, `OrderResting(orderId, side, price, remainingQty)` on `orders.trades` — then **layout freeze**. Gateway: deposit endpoint (L8 closed; replaces deposit-on-registration, without treasury L7 — deviation recorded), `events.account` consumer → account projection (`GET /account`), public-feed consumer → L2 book (`GET /marketdata/book` + push). Frontend: book, order form, balances, own orders with cancel, tape. `just demo`/README/e2e fixed | Without it there is no "working installation" in the guidelines' sense: the committee looks through the UI, not the WAL. Never derive balances in the gateway from trades — that duplicates ledger logic |
| **R18** | **Engine checkpointing**                                                                           | State snapshot (book + ledger + seq/id counters + offset watermark) every N records or on demand, CRC-framed, replay = last snapshot + journal tail, truncation of older records; **measurement:** recovery time vs journal size, with and without checkpoint                                                                                                                                                                                                                                                                   | Recovery is O(whole log) today; after an hour of crowd that is millions of records. A classic DB topic in its deterministic-state-machine form; 20–30 h                                                  |
| **R19** | **Freezing tests**                                                                                 | Golden bytes for `CommandCodec`, both event codecs and WAL records; pinning of the WebSocket JSON shape (done: the e2e test asserts each frame's exact key set on the real socket) and of `GET /marketdata/candles`                                                                                                                                                                                                                                                                                                             | Layouts are the contract between the JVM, the tape-store and the frontend; gap listed in `testing.md`                                                                                                    |
| **R20** | **`rust-core/` and `submitOffer`**                                                                 | `rust-core/` out of the thesis repo (separate repo or branch; not on `main`); `submitOffer` either wired into `MatchingRunner` with a rejection metric or removed — decided at the 15.11 freeze                                                                                                                                                                                                                                                                                                                                 | A half-built directory and dead code in a thesis repo = questions at the defense                                                                                                                         |

---

## 4. Scope — layers

### Core (without this there is no thesis)
1. **JVM spot platform closed** (R17): engine + ledger + WAL + Kafka + gateway with
   projections + ZI crowd + frontend with book/order form/balances/orders; `just demo`
   and e2e through the gateway.
2. **Engine checkpointing** (R18) with a measured recovery time.
3. **DST minimal** (R11) + conservation property test (jqwik) + freezing tests (R19).
4. **Tape-store C++ minimal viable** (R10, gate 15.01) + comparison with TimescaleDB
   (ingest + range query).
5. **Documentation** required by the thesis type: `Engine` boundary and layouts
   (short spec), tape-store design doc, user documentation (does not exist yet) and
   programmer documentation (`docs/` + ADRs, exists).

### Extras
6. Candle operator in the tape-store with equivalence vs `candles_5s`; a market maker
   in the crowd; stylized facts (2 figures); Kafka latency budget (1 figure); a private
   WebSocket instead of polling `GET /account`; the crowd in the k8s manifests.

### Further work (to be written up, NOT built)
- Second native core with golden replay (rev. 2 R5–R9), perp/margin, LLM,
  manipulation, replication/failover, Disruptor, treasury (L7), transfer model in the
  ledger (L1 variant B), full DST fuzzer, concurrency/MVCC/delete in the tape-store.
- Candidate to build after DST if time allows (ADR-0012): type-level reservations —
  `reserve` returns a `Reservation` holding the wallet, the `Order` carries it,
  `release`/`settle` take it, so a release without a reservation does not compile — with
  an explicit `reserved` field, `BalanceChanged(available, reserved)` and a
  `reserved >= 0` assertion. Costs a hot-path refactor and a re-benchmark.

---

## 5. Cut order (if December/January shows delays)

1. Extras (§4 item 6) — disappear silently, the market maker first.
2. TimescaleDB comparison → one figure (range scan); candle operator → range scan only.
3. Checkpointing → on-demand snapshot without truncation (the measurement stays).
4. DST → minimal version (never cut to zero — it is cheap and the most valuable).
5. **Tape-store entirely → "further work"** (the thesis stands as a closed platform +
   checkpoint + DST with measurements; the "comparison with other solutions" then
   becomes a table of exchange-core/CoinTossX/LMAX/TigerBeetle + the recovery
   measurement).
6. Stylized facts → out (they are extras, so already gone at step 1).

Never cut: the closed JVM platform (R17), DST minimal, the measurement methodology, user
documentation.

---

## 6. Schedule (revision 3)

| Period          | Goal                          | Deliverable / gate                                                                                                                                                                                                                                                                                                                                             | Hours |
|-----------------|-------------------------------|----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|-------|
| **until 30.09** | Formalities + contract        | **Advisor talk: scope delta and new title** + topic registration. Contract R17 closed: `OrderAccepted`, `BalanceChanged`, `OrderResting`, codecs, tests → **layout freeze**. `docs/thesis-plan.md` synced                                                                                                                                                    | 15–25 |
| **October**     | Closing the exchange          | Gateway: deposit endpoint (done), account and book projections, endpoints. Frontend: book, order form, balances, orders with cancel, tape. `just demo`/README/e2e fixed. Golden bytes + JSON pinning (R19). `submitOffer` decision, `rust-core/` off `main` (R20). 15-445: buffer pool / B+ tree (course, outside the budget); 2-page tape-store design doc | 50–70 |
| **1–15.11**     | JVM freeze                    | JVM platform frozen; `Engine` boundary + layouts (short spec) by 30.11; user documentation (draft); JVM measurement baseline                                                                                                                                                                                                                                   | 15–25 |
| **15.11–20.12** | Tape-store I                  | Pages + buffer pool + B+ tree (insert, range scan) in fresh C++ after 15-445 training; unit tests. **Gate 20.12: range scan on `(ts, seq)` over tape data passes**                                                                                                                                                                                            | 60–80 |
| **20.12–15.01** | Tape-store II + checkpoint    | Tape-store: redo-only WAL + recovery + `events.market` consumer → **gate 15.01: minimal viable**. Engine checkpointing (R18) with the recovery measurement. Code frozen                                                                                                                                                                                       | 40–60 |
| **January**     | DST + measurements + text     | DST minimal (R11) + jqwik conservation; campaign: tape-store vs TimescaleDB (ingest, range scan, same data), recovery with/without checkpoint, engine throughput/latency; full text, user and programmer documentation, APD ≥ 7 days before the defense                                                                                                     | 60–90 |
| **February**    | Defense                       | Demo: live market → kill -9 → recovery from checkpoint (counter) → candles from the tape-store → bars vs Timescale                                                                                                                                                                                                                                             | 15–25 |

Total: 255–375 h — within the budget without touching the upper edge. Rules: spec before
implementation; code frozen before the campaign; measure once; course hours (15-445, the
Rust/C++ courses) do not count towards the thesis budget, but their material does.

**In parallel (outside the budget):** MSc applications — TUM window 1.01–31.05.2027,
Dresden per faculty; Petrov as flexible reading.

---

## 7. Measurement chapter

- **Apparatus:** open loop, intended-start-time, HdrHistogram (`.hlog`), preallocation,
  warmup discarded, validation by an injected pause; two independent full runs. For the
  tape-store: Google Benchmark or a custom harness feeding the same analysis pipeline.
- **Engine:** throughput and p50/p99/p99.9 layered (matching / +ledger / +WAL fsync
  per-batch / per-record / off); end-to-end through Kafka as a latency budget (1 figure,
  extra). Reference points: exchange-core, CoinTossX.
- **Recovery:** recovery time vs number of journal records, with and without checkpoint;
  one figure, two curves.
- **Tape-store vs TimescaleDB:** tape ingest (records/s) + range query by time (and
  candles if the operator made it), same data, same hardware, cold and warm cache;
  honestly name the class difference (single-purpose engine vs full database).
- **Realism (extra):** fat tails + volatility clustering (2 figures).
- **Machine:** Linux desktop, performance governor, turbo/SMT/THP off, isolated cores,
  disjoint generator; documented flags (JIT/GC, `-O3`/`-march`).
- **Statistics:** percentiles + bootstrap CIs; Kalibera & Jones.

---

## 8. Design documents

- **`Engine` boundary description (short spec, appendix):** `apply` + events out,
  price-time semantics, order types, ledger model (reserve → settle → release, NSF),
  codec layouts (`OrderCommand` 35/17/18B, `MarketEvent`/`AccountEvent` with the 17B
  header + the new R17 events, WAL 33/59/34B + `[len][crc32]` frame, the R18 snapshot
  format), injectable clock and timestamp-as-argument, watermarks and offset
  idempotence, bounded MPSC + one writer thread + batch draining + group commit.
  **Fixed-width codecs stay for good** (protobuf struck).
- **Tape-store design doc (2 pages, October):** page format (slotted, header, CRC),
  buffer pool (size, replacement policy, pin/unpin), B+ tree (key `(ts, seq)`, fanout,
  split, insert only), WAL (redo-only, frame, fsync per batch), recovery (redo from the
  last checkpoint), tape consumer (Kafka offset in the WAL as in the engine), query API
  (range scan, optionally candles).
- **DST scenario set:** crash before `sync`, after `sync` before flush, after flush
  before offset commit, torn write of the last frame, lying fsync, restart mid-batch —
  each: recovery + state == model.

---

## 9. Thesis structure

1. Introduction: goal, motivation, explicit contribution (closed platform + core with
   checkpoint and DST + storage engine vs TimescaleDB).
2. Review: exchange-core, CoinTossX, LMAX, TigerBeetle, TimescaleDB, ABIDES (crowd
   context); positioning: the exchange as a database.
3. Requirements and use cases (user, bot, operator).
4. Platform architecture: engine, ledger, WAL, Kafka (two durability layers —
   deliberately), gateway with projections, frontend; the `Engine` boundary.
5. Spot market mechanics + the agent crowd.
6. Durability and recovery: WAL-before-match, watermarks, republish, checkpointing; DST
   as proof.
7. Tape-store (C++): pages, buffer pool, B+ tree, WAL/recovery, [candle operator].
8. Evaluation: methodology, engine measurements, recovery, tape-store vs TimescaleDB,
   [stylized facts], threats to validity.
9. User and programmer documentation.
10. Summary, limitations, further work (including rev. 2's second native core).

---

## 10. Defense demo (the first 90 seconds)

A live market from the crowd (chart + book + tape + counter) → a user places an order
from the UI, sees it in the book and their balance → **kill -9 matching-service,
recovery from checkpoint in front of the committee (counter: N records in the journal,
M since the checkpoint, time), the market comes back, the user's order is still in the
book** → candles from the tape-store next to candles from Timescale, identical → slide:
bars tape-store vs Timescale + recovery with/without checkpoint.

"The one memorable thing": this exchange is a database — it survives kill -9 and stores
its tape in its own engine.

---

## 11. To confirm with the advisor (immediately)

- **Scope delta and new title** (LLM/perp out since rev. 2; second native core out since
  rev. 3; tape-store C++ + checkpointing + DST in) — before topic registration.
- Thesis language; length; APD and defense dates.
- Whether the `Engine` boundary description + the tape-store design doc as appendices
  satisfy the "programmer documentation" requirement; how broadly to read "user
  documentation".
- Whether tape-store vs TimescaleDB (a class difference) suffices as "comparison with
  other solutions", or whether to add an engine table (exchange-core/CoinTossX/LMAX).

---

## 12. Key literature

**Markets and agents:** Cont (2001); Gode & Sunder (1993); Bouchaud et al. (2002);
Avellaneda & Stoikov (2008); ABIDES; Harris.
**Engines and ledgers:** CoinTossX; exchange-core; TigerBeetle (double-entry,
DST/VOPR); Fowler *LMAX*; Thompson — Disruptor.
**Storage/DB:** Petrov *Database Internals* (pages, B-trees, WAL); CMU 15-445 (Pavlo)
materials; Graefe on B-trees (selected); Mohan et al. — ARIES (checkpointing, redo);
Hellerstein, Stonebraker, Hamilton *Architecture of a Database System*; TimescaleDB
documentation (hypertables, continuous aggregates).
**Durability:** Kleppmann *DDIA*; Pillai et al. (OSDI 2014); Rebello et al. (ATC 2020).
**Methodology:** Kalibera & Jones; Georges et al.; Tene; Ousterhout; Shipilëv;
JMH/Google Benchmark documentation.
**DST:** FoundationDB materials (testing talk), TigerBeetle VOPR — as engineering
context.

---

## 13. First steps (this week)

1. **Email/meeting with the advisor: scope delta + new title** — before registration.
2. Contract R17: ~~`OrderAccepted`~~ (done, with `clientOrderId` — ADR-0008; now the
   whole order, plus private `OrderFilled` / `OrderCancelled` and deposit quantities —
   ADR-0011), ~~`BalanceChanged`~~ (done, available balance per asset per command, with
   `OrderExpired` and `INVALID_ORDER` — ADR-0012), ~~`OrderResting`~~ (done as `OrderAdded` on the anonymous L3 feed
   `events.market` — ADR-0010; seq now stamped per stream by the translator — ADR-0009)
   (codec layouts, tests, golden bytes) → layout freeze.
3. `rust-core/` off `main` (R20).
4. Tape-store design doc draft (2 pages); DST scenario list.
5. Steer C++ course exercises and 15-445 projects "towards" the tape-store where
   possible.
