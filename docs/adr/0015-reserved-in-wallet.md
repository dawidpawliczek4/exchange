# ADR-0015: `BalanceChanged` carries the reserved balance next to the available one

Status: accepted · Date: 2026-10-25 · Partially supersedes [ADR-0012](0012-market-orders-expire-and-balances-are-published.md)

## Context

[ADR-0011](0011-private-stream-is-self-sufficient.md) made `account.events` sufficient on
its own. [ADR-0012](0012-market-orders-expire-and-balances-are-published.md) added
`BalanceChanged` with the available balance only, because the ledger had no reserved
figure to publish: reserving subtracts from the balance, and the book is the registry of
what is reserved. The owner was to derive reserved funds from its open orders, price times
remaining for a buy, remaining for a sell.

The account projection in the gateway is the first consumer to do that derivation, and it
shows two problems.

- The derivation is the ledger's reservation policy. A limit buy reserves at its limit
  price, a market buy at the price the book quotes, a sell in units, and a filled buy gets
  its price improvement back. A projection that computes reserved funds carries a second
  copy of that policy, in another module and language, with nothing that keeps the two
  aligned. A change in the ledger would silently make the projection wrong.
- The stream is sufficient only for a reader that knows that policy. The reserved amount
  of a market buy cannot be computed from its events at all. It is zero only because the
  order is immediate-or-cancel and never rests. ADR-0011's promise holds for the stream
  plus the documentation, and not for the stream alone.

TigerBeetle keeps pending amounts as explicit counters on the account next to posted
ones, and checks nonnegativity against both.

Four variants were considered:
- keep the derivation in every consumer, as ADR-0012 decided;
- an explicit reserved amount per asset in the wallet, published in `BalanceChanged` next
  to the available balance;
- an explicit reserved amount in the wallet, published as a separate event;
- the full pending/posted model, with counters for pending and posted debits and credits
  per asset, as in TigerBeetle.

## Decision

The wallet holds a reserved amount per asset next to the available one. Reserving moves
funds from available to reserved, a release moves them back, and settlement takes the
paying leg from reserved. On a partial fill of a buy, reserved decreases by the limit
price times the filled quantity, and the price improvement returns to available, so
reserved stays the limit price times the remaining quantity.

`BalanceChanged` carries both amounts. The body gains an 8-byte reserved amount after the
balance, and the event grows from 34B to 42B. The pair is what the wallet holds after the
command, and the engine sums nothing. A total is for a widget to add.

A balance is touched when either counter changes. Settlement therefore touches the
payer's balance, which ADR-0012 did not report. A trade yields up to four balance
changes, two per party. The rule of one event per touched balance per command, after the
command's other facts, in first-touch order, is unchanged.

Two guards hold the counter to the book.
- At runtime, after every mutation, both counters are nonnegative. A violation is a
  bookkeeping bug and fail-stops the engine, like a release without a wallet in ADR-0012.
  The check is constant-time.
- In tests, reserved equals the limit price times remaining over open buys and remaining
  over open sells, per user and asset, after every command. This walks the book and stays
  out of the hot path. It is the shape the conservation property test takes.

Why not the others:
- Keeping the derivation in consumers duplicates the reservation policy, as described in
  Context.
- A separate event: available and reserved change in one mutation. Two events would show
  a state the engine never held, and the events carry no command id to pair them.
  ADR-0012 sends one event with the final state for that reason.
- The pending/posted model reconstructs history on the account, and the WAL already holds
  it. Two counters per asset are enough for a wallet without double-entry bookkeeping.

Type-level reservations, a reservation object the order carries, are not part of this
decision. The counter does not depend on the type.

## Consequences

- An account projection upserts two numbers per balance change. It needs no open orders
  to show locked funds, and it can check available plus reserved against deposits.
- The engine has two sources of truth for reserved funds, the counter and the book. The
  runtime guard catches an underflow; the equality with the book is checked only in tests.
- The counter with the nonnegativity guard catches a release without a reservation at
  runtime, on its first occurrence. Type-level reservations would catch it at compile
  time, and that is now the only difference they make. They move to the end of the
  further-work list in `docs/thesis-plan.md`.
- `BalanceChanged` grows from 34B to 42B, and the account stream gains the payer-side
  balance change on every trade. Existing topics must be wiped once. The WAL and the
  commands are unchanged.
- In ADR-0012, "available balance only" and "up to three balances per trade" no longer
  hold. Its other decisions stand.
- The ledger keeps a number the book already implies. That redundancy is the price of a
  stream that needs no knowledge of the reservation policy.
