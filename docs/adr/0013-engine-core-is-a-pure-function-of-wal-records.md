# ADR-0013: The engine core is a pure function of WAL records; `OrderService` is only its shell

Status: accepted · Date: 2026-09-30

## Context

`OrderService` did two jobs in one class:

- **The shell:** the bounded queue, the `matching-writer` thread, WAL append, the
  group-commit `sync()`, the source-offset watermark, the order-id counter and the
  callers' futures.
- **The exchange:** the book, the ledger and the apply path (validity, duplicate and
  funds checks, matching, settlement, `BalanceChanged`).

Live processing and `recover()` already shared the apply methods, but reached them from
two different shapes: a staged command plus a pre-built `Order` on the live path, a
decoded `WalRecord` on replay.

The next steps need the exchange on its own:

- **Checkpointing (R18)** snapshots the exchange state, which should be one object rather
  than fields picked out of a class that also holds a queue and a thread.
- **DST and the conservation property tests (R11)** apply thousands of commands
  synchronously and check invariants between them. A writer thread, a queue and a
  command log only get in the way.

## Decision

**`Engine` (`application/`) is the pure core.**
- It owns `OrderBook` and `Ledger` and exposes one method,
  `List<Fact> apply(WalRecord record)`.
- It has no threads, no I/O, no clock and no `seq`. The record already carries the
  command's timestamp and, for a place, the order id.

**Its input is the WAL record, not the command.**
- The live path builds the record, appends `WalCodec.encode(record)`, syncs, and only then
  calls `engine.apply(record)`.
- Recovery decodes the same record and calls the same method.
- One input type for both paths means they cannot drift apart. WAL-before-match stays
  visible in the shell: nothing reaches `apply` that is not durable.

**`OrderService` keeps only the shell.** Its public API is unchanged, so
`MatchingRunner` and the benchmark are untouched.

## Consequences

- Tests can drive the exchange directly (`EngineTest`), without a thread or a log.
  Moving the pure scenarios out of `OrderServiceTest` is a follow-up.
- The order-id counter still lives in the shell and is restored from the journal on
  recovery. Moving it into `Engine`, so that a snapshot is book + ledger + counter, is
  planned together with the checkpoint format. It also drops the id from the place record
  (59B → 51B), which needs one journal wipe.
- The apply path is moved verbatim, and its internal clean-ups are separate steps:
  - a `verdict(order)` function;
  - buyer/seller derived on `Matched`;
  - one reservation function shared by place, cancel and expiry;
  - `Ledger` producing the `BalanceChanged` facts itself.
- The name `Engine` matches the boundary in `docs/thesis-plan.md` ("`apply` + events
  out").
