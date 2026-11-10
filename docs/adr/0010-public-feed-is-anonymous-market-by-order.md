# ADR-0010: The public feed is an anonymous market-by-order (L3) stream on `market.events`

Status: accepted · Date: 2026-09-28

## Context

The public topic `orders.trades` had two problems.

It **leaked identities**. Every trade carried `makerUserId` and `takerUserId`, and every
cancel carried the owner's `userId`. These went to every `/marketdata/events/stream`
WebSocket client and into the gateway's `trades` table. From the public feed alone anyone could reconstruct
another participant's position, PnL and style, and trade against it. No venue publishes
this. Nasdaq ITCH, Coinbase's `full` channel and Kraken's L3 feed carry order ids only (ITCH
has opt-in attribution per order). A participant learns about their own fills privately.

It **could not rebuild a book**. Nothing said that an order had rested. A consumer saw
trades and cancels against order ids it had never been introduced to. The planned L2 book
projection (`GET /marketdata/book`) and a thesis-level claim that "any consumer can
rebuild the book from the feed" were impossible.

[ADR-0009](0009-engine-emits-facts-wire-is-a-projection.md) made the fix a wire-only
change. The engine already emits `Matched` with both identities and settles from it, so
the public trade no longer has to carry user ids for anyone inside the engine.

Two questions were considered.

- **Publish the taker's lifecycle** (Coinbase-style `received` / `open` / `match` / `done`),
  or only changes to the book (ITCH-style)? The taker is never in the book while it
  matches, so it changes no book state beyond what its trades already describe. It is
  still identifiable through `takerOrderId`, which groups a multi-level sweep and links to
  its later `OrderAdded`. Orders that change nothing (rejects, a market order into an
  empty side) are not market state. Their owner learns about them privately. The full
  lifecycle would roughly double the event count and add nothing to a rebuild. **ITCH-style
  was chosen.**
- **Who decides that an order rested.** `OrderService` could re-derive it after `submit`
  ("limit with remaining quantity"). That would duplicate the book's rule, and the copy
  would drift silently once IOC/FOK, post-only or self-trade prevention change the book's
  decision. An L3 consumer would then diverge unnoticed. **The book announces it.** It emits
  a `Rested` fact from the branch that puts the order into its level.

## Decision

The public topic is renamed **`market.events`** (`Topics.MARKET`). It carries three
events, all anonymous:

| Type | Event          | Body (after the 17B header)                              | Emitted                                          |
|------|----------------|----------------------------------------------------------|--------------------------------------------------|
| 0    | `TradeEvent`   | `makerOrderId, takerOrderId, takerSide, price, quantity` | every match, at the resting price                |
| 1    | `OrderDeleted` | `orderId`                                                | a successful cancel                              |
| 2    | `OrderAdded`   | `orderId, side, price, quantity` (the resting remainder) | a limit order rests, after that command's trades |

`contracts.Trade` and `CancelEvent` are gone. A consumer rebuilds the book with three
rules:
- `OrderAdded` → put;
- `TradeEvent` → reduce `makerOrderId`, drop it at 0;
- `OrderDeleted` → remove.

The engine gains the `Rested` fact, produced by `OrderBook.submit`, which now returns
`List<Fact>` in the order things happened. `FeedTranslator` maps `Matched` → `TradeEvent`,
`Rested` → `OrderAdded` and `Cancelled` → `OrderDeleted`.

The gateway stops passing contract records to Jackson. `/marketdata/events/stream` frames
are gateway-owned DTOs with a `type` discriminator (`trade`, `orderAdded`, `orderDeleted`),
pinned by exact-string tests. The `trades` table drops `maker_user_id` / `taker_user_id`
and gains `taker_side`.

## Consequences

- The public feed reveals order ids, sides, prices and quantities, but not who is behind
  them. Identities and per-user outcomes belong to `account.events`, which gets a private
  per-party fill/close lifecycle when the account projection needs it.
- Any consumer that reads from the start can rebuild the full book. The next steps (an L2
  projection in the gateway, the C++ tape-store) consume this stream as it is.
- The tape can be coloured by aggressor side without joining anything.
- A consumer that starts mid-stream cannot rebuild the book: it has no snapshot. Snapshots
  or a book-at-seq endpoint come with checkpointing or the L2 projection.
- Event volume grows: every resting order adds one public event, which dominates under the
  bot crowd.
- The wire format and the topic name change incompatibly: `just compose-reset`, k8s
  `KafkaTopic` renamed, `V1__init.sql` edited in place. The WAL is untouched, because the
  input side did not change.
- Earlier ADRs keep saying `orders.trades`; they record decisions made under that name.
