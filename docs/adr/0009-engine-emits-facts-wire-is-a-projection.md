# ADR-0009: The engine emits domain facts; the wire events are a projection in the matching-service

Status: accepted · Date: 2026-09-28 · Partially supersedes [ADR-0006](0006-recovery-republishes-unpublished-events.md)
(who stamps `seq` and who filters on the watermarks; its invariant stands)

## Context

The engine built the contract events itself. `OrderBook` created `TradeEvent`/`CancelEvent`
and stamped the market `seq`, and `Ledger` created the account events and stamped the
account `seq`. `OrderService` even settled the ledger by reading `makerUserId` back out of
the public `Trade`.

Two planned changes do not fit that shape:

- **An anonymous public feed.** The public trade will drop user ids. The engine then
  needs the maker's identity from somewhere other than the event it publishes.
- **A private per-user lifecycle** (fills, order closed, balance changes). One match
  becomes one public trade *and* a private event for each party.

A single thing that happened in the engine therefore becomes 0..n events on different
streams. Deciding which stream sees what, and what it may reveal, is a wire policy. It
is not matching logic.

The `seq` placement follows from this. `seq` is an **output** sequence number: the
position of an event in its published stream. It is not the input sequence, which Kafka's
`orders.commands` partition and the single writer already provide. It lived in
`OrderBook` and `Ledger` only because they happened to build the events. Once one fact
expands into a stream-dependent number of events, only the code doing the expansion can
count them.

Three `seq` schemes were considered:

- **Per stream, contiguous** (today's semantics). A consumer detects a lost event from a
  gap in the numbering, which an L3 book rebuild and a reconnecting WebSocket client
  both need.
- **One global counter across streams.** It would give a cross-stream order. Every topic
  then has gaps by design, so loss detection is gone.
- **(command number, index within the command).** This inherits the input order and
  makes the translator stateless. The id has two parts, it has no per-stream gap
  detection, and the `trades` primary key would change.

## Decision

The engine emits its own immutable **facts** (package `engine.fact`, sealed `Fact`) through
one port, `EngineOutput.emit(timestamp, facts)`. `emit` is called once per applied
command, both live and during `recover()`. The timestamp is the command's WAL timestamp.
The facts are:

- `Deposited` / `DepositFailed`
- `Accepted` (the full order as placed)
- `Rejected` (engine-own `RejectReason`)
- `Matched` (both order ids, both user ids, taker side, price, quantity)
- `Cancelled` (the order and its remaining quantity)
- `CancelFailed`

Facts carry more than today's events need, so reshaping the wire does not touch the
engine. Commands stay contract types: only the engine's output is decoupled. `Side` and
`Asset` are shared with the input vocabulary.

`OrderBook` returns `Matched` facts and the removed `Order`. `OrderService` settles from
`Matched`. Neither `OrderBook` nor `Ledger` has a `seq` any more.

`FeedTranslator` in `:matching-service` maps facts to contract events and stamps `seq`
**per stream, contiguously**, starting from 0 and counting from the first WAL record.
It is constructed with the two published watermarks that
`MatchingRunner` reads from Kafka, and drops every event whose `seq` is at or below its
stream's watermark. `recover()` no longer knows about watermarks: it emits every fact of
the journal and the translator discards what was already published. The cut applies to
recovery only. Once the `OrderService` constructor returns, the runner calls
`translator.recovered()` and live events are never dropped. This matches the previous
behaviour, where only `recover()` compared against the watermarks. A journal wiped while
the topics are kept (tests share one Kafka cluster across fresh journals) must not have
its live events silently swallowed. `KafkaEngineOutput`
encodes the translated events and sends them on the single producer.

The translator stays in `:matching-service`. If a second user needs it (DST, an end-to-end
benchmark), it becomes a library module. It never becomes a separate process: a second hop
would give up the single-producer, flush-before-commit property that ADR-0006's prefix
invariant rests on.

## Consequences

- The engine is free of wire concepts. It knows nothing of topics, publication or
  `seq`. Public-vs-private policy has one home.
- ADR-0006 holds unchanged in substance. Replay yields the same facts with the same WAL
  timestamps. The translator is a pure function of that ordered stream plus two counters,
  so the republished events are still byte-identical.
- The translator's counters are derived state. They are rebuilt by replaying the journal
  from its first record. Once engine checkpointing exists, a snapshot must include the
  two counters next to the book and the ledger.
- Tests split along the same line. `OrderServiceTest` asserts facts.
  `FeedTranslatorTest` asserts the mapping, the per-stream numbering and the watermark
  cut. `MatchingRunnerIntegrationTest` is the proof that the wire did not change.
- `OrderServiceLatencyBenchmark` now stops at the facts and no longer includes event construction.
  Earlier archived numbers are not directly comparable on that point.
