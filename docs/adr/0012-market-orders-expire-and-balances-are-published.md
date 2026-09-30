# ADR-0012: Market orders expire visibly, malformed orders are `INVALID_ORDER`, balances are published per command

Status: accepted · Date: 2026-09-30

## Context

[ADR-0011](0011-private-stream-is-self-sufficient.md) made `account.events` sufficient on
its own, as far as existing facts allowed. Three gaps needed the engine itself:

- **The remainder of a market order vanished silently.** The book never rests a market
  order, which was already the behaviour but had no record. `ledger-design.md` L4 only
  mentions that the book drops the remainder. The owner could only infer the loss from
  its own `OrderAccepted(market = true)`.
- **Malformed orders were reported as `NSF`.** Orders with `qty <= 0`, a limit
  `price <= 0`, or a limit `price × qty` that overflows `long` were rejected with `NSF`.
  The gateway already refuses the first two, but raw Kafka producers such as the bot crowd
  do not go through it.
- **Balances were invisible.** `Ledger` mutated wallets and emitted nothing.
  `ledger-design.md` had sketched `BalanceChangedEvent(available, reserved)`, but
  reservations are implicit (L3): there is no `reserved` field.

Market-order semantics differ between venues. Crypto venues (Binance, Coinbase) treat a
market order as immediate-or-cancel, and Binance reports the cancelled remainder as
`EXPIRED`. CME turns a market order into a limit at a protection price, and that limit can
rest. Some equity venues rest the remainder depending on the session phase.

## Decision

**A market order is immediate-or-cancel.**
- The book announces an unfilled remainder with an `Expired` fact. It comes from the
  branch opposite to `Rested`, so the book alone still decides what happens to a remainder.
- The translator maps `Expired` to a private `OrderExpired`: account type 7, 49B,
  `[userId][clientOrderId][orderId][expiredQty]`. Nothing is published, because the order
  never entered the book.
- A market order into an empty side is still `Accepted`, followed by `Expired` for the
  whole quantity. It is a valid execution, not a rejection, and
  accepted = Σ fills + expired always holds.
- The asset release of a market sell is driven by the `Expired` fact.

**Malformed orders are `INVALID_ORDER`.** `RejectReason` gains the value in both the
engine and the contract (byte 2). An order is malformed when:
- `qty <= 0`;
- it is a limit order with `price <= 0`;
- it is a limit order whose `price × qty` overflows.

Two further rules:
- The price of a market order is ignored.
- A market buy that the book prices beyond `long` stays `NSF`, because that depends on the
  book, not on the order.

The checks run in this order: invalid, then duplicate `clientOrderId`, then funds.
`DepositRejected` gets no reason; its quantity says enough.

**`BalanceChanged(userId, asset, balance)`**, account type 8, 34B:
- **Available balance only.** It is exactly what `Wallet` holds. The owner derives
  reserved funds from its open orders on `account.events`: `price × remaining` for a buy,
  `remaining` for a sell. That keeps ADR-0011's rule.
- **Per asset.** Only the asset that changed is sent.
- **One per touched `(userId, asset)` per command.** It carries the final state and comes
  after all of that command's other facts, in first-touch order, so a republish stays
  byte-identical. The mutations inside one command share a timestamp and nobody can
  observe them in between, so intermediate states would carry no information.
- Rejections, failed cancels and failed deposits change nothing and emit none.

**Mechanism.** Every mutating `Ledger` method takes a `TouchedBalances` collector.
`OrderService` creates it for one command and turns it into facts afterwards.
- The compiler forces every mutation to report what it touched.
- The ledger keeps no working state beyond balances.

Two alternatives were rejected:
- A "touched" list kept inside the ledger adds state that must be drained on every path.
- Having `OrderService` derive the touched balances itself would duplicate that knowledge,
  and a forgotten case would silently yield a wrong client balance.

**A missing wallet is a zero balance.**
- Reserving `0` succeeds without creating a wallet. Without this, the same market buy into
  empty asks would be `Accepted` or `NSF` depending on whether the user had ever deposited.
- A failed reservation creates nothing.
- `release*` and `settle` fail loud with `IllegalStateException` when the wallet is
  missing: a release without a reservation is a bookkeeping bug, so the engine fail-stops.

## Consequences

- An account projection can compute everything from `account.events`: open orders, fill
  state, cancels, expiries and balances.
- The account stream grows again: a trade now adds two fills and up to three balances next
  to its one public event.
- Reserved funds are not on the wire. A widget that shows only balances must still follow
  open orders to show what is locked.
- The "wallet exists" invariant of `release`/`settle` is asserted, not enforced by
  construction. The R11 conservation property test is what verifies the bookkeeping.
- Further work, recorded in `docs/thesis-plan.md`:
  - type-level reservations: `reserve` returns a `Reservation` that the order carries, and
    `release`/`settle` take it, so a release without a reservation does not compile;
  - together with them, an explicit `reserved` field and `BalanceChanged(available,
    reserved)` with a `reserved >= 0` assertion.
- The WAL and the commands are unchanged. The account wire only gains types 7 and 8 and a
  reason byte; the layout freeze (golden bytes, R19) follows as a separate step.
