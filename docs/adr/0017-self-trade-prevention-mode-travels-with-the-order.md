# ADR-0017: The self-trade prevention mode travels with the order

Status: accepted · Date: 2026-12-26

## Context

The engine matched a user's order against the same user's resting order. Funds were
conserved, but one user could print volume and candles at no cost.

An order that meets its own user's resting order can cancel the resting order, stop itself,
or do both. Venues offer these variants under the name self-trade prevention. The open
question was who picks the variant:
- one fixed rule for the exchange;
- a setting of the matching service;
- a field on each order.

Recovery replays the journal through the current engine
([ADR-0013](0013-engine-core-is-a-pure-function-of-wal-records.md)). A setting changed
between a crash and a restart would give replayed orders another outcome than the
published one.

## Decision

Every place command and its WAL record carry a mode. The mode of the incoming order
decides, and the mode of a resting order has no effect, so the book and the snapshot do
not store it.

| Mode           | Resting order | Incoming order        |
|----------------|---------------|-----------------------|
| `CANCEL_MAKER` | cancelled     | keeps matching        |
| `CANCEL_TAKER` | stays         | its remainder expires |
| `CANCEL_BOTH`  | cancelled     | its remainder expires |

The rule applies when the own order is next in price-time priority. Fills made with other
users before that point stand. A market buy reserves cash only for what it can buy from
others under its mode.

A cancelled resting order yields the same facts as a cancel command, and a stopped
incoming order the same facts as an unfilled market order. No event layout changes.

The gateway defaults to `CANCEL_MAKER`, because the newest order is the user's latest
intent. There is no mode that allows a self-trade.

## Consequences

- No trade has the same user on both sides, and a property test checks it for all modes.
- A limit order can now expire. The account stream does not say why, so a client infers a
  self-trade from the order type.
- The place command grows from 35B to 36B and its WAL record from 51B to 52B. Existing
  journals and topics must be wiped once.
- The check is per account. One person with two accounts can still trade with themselves,
  and detecting that is given up.
- Benchmark results from before this change are not directly comparable, because some
  matches in the workload become cancels.
