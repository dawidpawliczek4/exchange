# ADR-0008: Orders are acknowledged privately and addressed by a client-chosen id

Status: accepted · Date: 2026-09-26

## Context

The engine assigns order ids at WAL-append time, and before this decision only public
trades and cancels carried them. An order that rested without trading had an id its owner
could not learn, so it could not be cancelled. That blocked a market maker in the crowd and
the planned "own orders with cancel" view.

An acknowledgement event has to be correlated with the command that caused it. Three
variants were considered:

- **Per-user ordering.** The n-th acknowledgement for a user belongs to the user's n-th
  place, with no id in the event. This breaks when several producers act for one user
  (browser tabs, gateway replicas): nobody knows its own position in the partition. It
  also breaks after an unknown produce outcome (a timeout leaves the counter off by one
  forever, undetectably) and after a consumer restart mid-stream.
- **The command's Kafka offset.** The producer learns the offset from `RecordMetadata`,
  and the WAL already stores it. No wire change is needed, but the contract becomes tied
  to the transport, which the deterministic-simulation and tape-store work want to stay
  independent of.
- **A client-chosen id.** This is FIX `ClOrdID`, Binance `newClientOrderId`, Kraken
  `cl_ord_id` and Coinbase `client_order_id`. It works across producers, restarts and
  lost responses, because the client holds the id before it sends anything.

Venues differ on what they enforce. Binance and Kraken require the id to be unique among
the account's **open** orders and reuse it once the order is done. Coinbase treats a
repeat as an idempotent success.

## Decision

`PlaceOrderCommand` carries an 8-byte `clientOrderId`. Every place ends in exactly one
private event on `account.events`: `OrderAccepted(userId, clientOrderId, orderId)` once it
has passed all checks and its reservation, or `OrderRejected(userId, clientOrderId,
reason)`. Market orders follow the same rule.

Uniqueness is enforced by the engine among the user's open orders. `OrderBook` keeps an
index `(userId, clientOrderId) → Order` of resting orders. An order enters the index when
it rests and leaves it on a full fill or a cancel, so orders that never rest (market
orders, and limits filled on arrival) never enter it and their id is immediately
reusable. A place whose id is open is rejected with `DUPLICATE_CLIENT_ORDER_ID` before
reserve, so there is nothing to release. The check sits in the shared `apply` path, like
the NSF verdict ([ADR-0005](0005-nsf-verdict-at-apply.md)), so it is deterministic and
recovery rebuilds the index by replay.

Cancels address orders by `clientOrderId` alone (`CancelOrderCommand(userId,
clientOrderId)`), so a client can cancel before it sees the acknowledgement. A successful
cancel is public (`CancelEvent(userId, orderId)` on `orders.trades`). A cancel of an id
that is not open is private (`CancelRejected(userId, clientOrderId)` on
`account.events`), and the public feed carries nothing for it. `CancelStatus` is gone.

The gateway accepts an optional `clientOrderId` in `POST /order`. When the client omits
it, the gateway generates one below 2^53 so it survives a JavaScript `number`. The id is
always returned in the 202 response.

## Consequences

- Clients can correlate every outcome and cancel without learning engine ids. The
  crowd's cancel gap is closed on the contract side.
- The engine gains per-order state (a `HashMap` put/remove on the hot path for resting
  orders). Cancel no longer scans the whole book.
- Uniqueness covers only open orders, so it is not idempotency. Retrying a place whose
  first attempt filled or was cancelled creates a second order. The client guards
  against that by reading the acknowledgements, as it would on Binance.
- Ids from different users never collide, since the key includes `userId`.
- `account.events` and `orders.trades` are separate topics with no mutual ordering. A
  consumer may see an order's trades before its `OrderAccepted`, and must not assume
  otherwise.
- Wire and WAL formats change: place grows to 35B on the wire and 59B in the WAL, and the
  cancel record's id field is now `clientOrderId`. As with any format change, the journal
  volume is wiped.
