# ADR-0011: The private stream `account.events` is sufficient on its own

Status: accepted · Date: 2026-09-29

## Context

After [ADR-0010](0010-public-feed-is-anonymous-market-by-order.md) the public feed
carries no identities, so a user can no longer learn about their own orders from it.
`account.events` told a user only that an order was accepted or rejected and that a
cancel failed. Nothing followed:

- no fills;
- no private confirmation of a successful cancel (only the anonymous `OrderDeleted`);
- `OrderAccepted` carried two ids and nothing about the order itself;
- deposit events dropped the amount.

A client, or the planned account projection behind `GET /account`, therefore had to join
the private stream with the public one, or remember what it had sent. Bots bypass the
gateway, so the gateway cannot remember orders on their behalf.

Two formulations of the rule were considered:

- **Every event is self-contained.** No event needs any earlier event. That puts the
  remaining quantity into every fill, as FIX's `LeavesQty` does. For the maker, only the
  book knows that number.
- **The private stream is self-sufficient.** A client understands its events from
  `account.events` alone. It may join its own earlier events, such as `OrderAccepted`
  with its fills, but never needs `market.events`. This mirrors ADR-0010, where the public
  feed alone rebuilds the book. **Chosen.**

## Decision

`account.events` is sufficient on its own. The account events change as follows:

| Type | Event                                 | Change                                                                                                  |
|------|---------------------------------------|---------------------------------------------------------------------------------------------------------|
| 0, 1 | `DepositAccepted` / `DepositRejected` | + `quantity`                                                                                            |
| 3    | `OrderAccepted`                       | + `side`, `price`, `market`, `quantity`: the whole order as placed                                      |
| 5    | `OrderFilled`                         | new; one per party per match: own `clientOrderId` and `orderId`, side, `MAKER`/`TAKER`, price, quantity |
| 6    | `OrderCancelled`                      | new; `clientOrderId`, `orderId`, cancelled quantity; the public `OrderDeleted` stays                    |

The rules for fills:

- A fill carries no counterparty. Who traded with whom stays inside the engine.
- A fill carries no remaining quantity. The owner derives it from its `OrderAccepted`
  and its fills.
- A fill carries no link to the public trade. It is kept simple.
- One `Matched` fact yields the maker's fill and then the taker's fill, in that fixed
  order. This keeps a republish byte-identical. A self-trade gives one user two fills.

The fill must carry the maker's `clientOrderId`. Only the book has that id at match time,
so the `Matched` fact gains `makerClientOrderId` and `takerClientOrderId`. Facts carry
more than events need
([ADR-0009](0009-engine-emits-facts-wire-is-a-projection.md)). Everything else comes from
existing facts through `FeedTranslator`.

## Consequences

- An account projection can consume only `account.events`: open orders, their fill
  state, cancellations and deposits. It never synchronises with `market.events`, whose
  `seq` is independent.
- `seq` on `account.events` is one counter across all users. A single user's events have
  gaps by design. Only a reader of the whole topic, which will be the gateway projection,
  can detect a lost event. A per-user client gets snapshot plus updates from that
  projection, never the raw topic.
- The account stream grows: every trade adds two private events next to its public one.
- Still missing, for engine reasons (step C2, since closed by
  [ADR-0012](0012-market-orders-expire-and-balances-are-published.md)):
  - the lost remainder of a market order. Until then, the owner infers it from its own
    `OrderAccepted(market = true)`;
  - a distinct reason for invalid orders, which are reported as `NSF` today;
  - balances (`BalanceChanged`, emitted with the command that changed them).
- The layout changes incompatibly: deposits go from 26B to 34B, `OrderAccepted` from 41B
  to 59B, `OrderFilled` is 59B and `OrderCancelled` is 49B. This needs
  `just compose-reset`; the WAL is untouched.
