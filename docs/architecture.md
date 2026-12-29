# Architecture

The exchange is one matching engine behind Kafka, with a gateway, a bot crowd and a
trading UI around it. Running it is in [operations.md](operations.md). The reasons behind
the load-bearing decisions are in the [ADRs](adr/).

## Order path

```
gateway, bot crowd
  → commands
  → matching service: WAL → engine → feed translator
  → events.market  → gateway → market-data WebSocket ┐
                             → trades tape → candles ┴→ frontend
  → events.account → gateway → account projection → account endpoints
```

The engine never touches Kafka or Spring. It is framework-free Java behind two ports, and
the services adapt it to Kafka and HTTP.

## Modules

| Module              | Language              | Role                                                                          |
|---------------------|-----------------------|-------------------------------------------------------------------------------|
| `:contracts`        | Java                  | The wire: shared types, commands, both feeds and their codecs                 |
| `:engine`           | Java                  | Order book, ledger, the pure engine core, the single-writer shell, WAL format |
| `:matching-service` | Kotlin                | Hosts the engine off Kafka, translates facts to events, owns metrics          |
| `:app`              | Kotlin, Spring Boot 4 | Gateway: JWT auth, order REST, market-data WebSocket, trades tape, candles    |
| `:agent-crowd`      | Kotlin                | Seeded zero-intelligence bots with their own user rows, producing to Kafka    |
| `:frontend`         | Vue 3, TypeScript     | Trading UI with a candle chart, served by nginx in front of the gateway       |
| `:benchmark`        | Java, JMH             | Engine harnesses, see [benchmarking.md](benchmarking.md)                      |
| `:e2e`              | Kotlin, tests only    | Testcontainers Kafka and TimescaleDB, gateway and matching service in-process |

Contract types appear in the engine's public API, so the engine exports the contracts
module to its users. Nothing depends on the services.

## The wire

Every topic carries fixed-width binary values with string keys. The fixed-width codecs
are the long-term format; protobuf was struck from the plan. A field change edits the
record, its byte layout and its golden bytes together. Side, asset, liquidity and reject
reason are one byte each, with SELL as 0 and BUY as 1. The reject reason byte is the
reason's declaration order, so a reorder breaks the wire.

### Commands

The first byte is the type tag.

| Command | Type | Size | Layout                                                                                 |
|---------|------|------|----------------------------------------------------------------------------------------|
| place   | 0    | 36B  | `[1B type][8B userId][8B clientOrderId][1B side][8B price][1B market][8B qty][1B stp]` |
| cancel  | 1    | 17B  | `[1B type][8B userId][8B clientOrderId]`                                               |
| deposit | 2    | 26B  | `[1B type][8B userId][8B clientDepositId][1B asset][8B quantity]`                      |

The client chooses the client order id, and the id names the order for its whole life
([ADR-0008](adr/0008-order-acknowledgements-and-client-order-id.md)). A place whose id is
still open for that user is rejected. A cancel addresses the order by this id. The last
byte of a place is its self-trade prevention mode, numbered in the order of the table
under [order book](#order-book).

### Public market feed

The market feed is the anonymous market-by-order feed: order ids, never user ids
([ADR-0010](adr/0010-public-feed-is-anonymous-market-by-order.md)). Every event starts
with a 17-byte header holding sequence number, timestamp and type.

| Event          | Type | Total | Body                                                                 |
|----------------|------|-------|----------------------------------------------------------------------|
| `TradeEvent`   | 0    | 50B   | `[8B makerOrderId][8B takerOrderId][1B takerSide][8B price][8B qty]` |
| `OrderDeleted` | 1    | 25B   | `[8B orderId]`                                                       |
| `OrderAdded`   | 2    | 42B   | `[8B orderId][1B side][8B price][8B qty]`                            |

A consumer reading from the start rebuilds the book. An added order is put in the book, a
trade reduces the maker order and drops it at zero, a deleted order is removed. An added
order is the remainder that rested and follows the trades of its command. Only a
successful cancel deletes. The taker's lifecycle is not published, as in ITCH. The taker
order id groups a sweep and links it to a later added order.

### Private account stream

The account stream is the per-user stream, separate from the public feed. It uses the same
header, then a body that depends on the type.

| Event             | Type | Total | Body                                                                                 |
|-------------------|------|-------|--------------------------------------------------------------------------------------|
| `DepositAccepted` | 0    | 42B   | `[8B userId][8B clientDepositId][1B asset][8B quantity]`                             |
| `DepositRejected` | 1    | 42B   | `[8B userId][8B clientDepositId][1B asset][8B quantity]`                             |
| `OrderRejected`   | 2    | 34B   | `[8B userId][8B clientOrderId][1B reason]`                                           |
| `OrderAccepted`   | 3    | 59B   | `[8B userId][8B clientOrderId][8B orderId][1B side][8B price][1B market][8B qty]`    |
| `CancelRejected`  | 4    | 33B   | `[8B userId][8B clientOrderId]`                                                      |
| `OrderFilled`     | 5    | 59B   | `[8B userId][8B clientOrderId][8B orderId][1B side][1B liquidity][8B price][8B qty]` |
| `OrderCancelled`  | 6    | 49B   | `[8B userId][8B clientOrderId][8B orderId][8B cancelledQty]`                         |
| `OrderExpired`    | 7    | 49B   | `[8B userId][8B clientOrderId][8B orderId][8B expiredQty]`                           |
| `BalanceChanged`  | 8    | 42B   | `[8B userId][1B asset][8B available][8B reserved]`                                   |

A client understands its orders from its own account events alone
([ADR-0011](adr/0011-private-stream-is-self-sufficient.md)). Every place ends in exactly
one acceptance or one rejection. The acceptance describes the whole order as placed,
with the order id the engine assigned. The engine checks rejection reasons in this order:

| Reason                      | When                                                                     |
|-----------------------------|--------------------------------------------------------------------------|
| `INVALID_ORDER`             | quantity ≤ 0, limit price ≤ 0, or limit price × quantity overflows       |
| `DUPLICATE_CLIENT_ORDER_ID` | the client order id is still open                                        |
| `NSF`                       | insufficient funds, including a market buy the book prices beyond a long |

A cancel of an id that is not open yields a cancel rejection and nothing public. A
successful cancel yields a private cancellation next to the public deletion, and so does a
resting order cancelled to prevent a self-trade. Every match yields one fill per party,
maker first, with that party's own ids, side and liquidity flag. A fill carries no
counterparty and no remaining quantity. A market order is immediate-or-cancel, and its
unfilled remainder yields an expiry
([ADR-0012](adr/0012-market-orders-expire-and-balances-are-published.md)). An accepted
market quantity therefore equals its fills plus its expired quantity. The remainder of a
limit order stopped to prevent a self-trade expires too. Deposits echo their client
deposit id and quantity.

A balance change carries the available and the reserved amount of one asset after a
command ([ADR-0015](adr/0015-reserved-in-wallet.md)). A command emits one per user and
asset it touched, after its other events, in first-touch order. A balance is touched when
either amount changes, so a trade changes up to four balances.

### Ordering and sequence numbers

The account stream is keyed by user, so each user's events stay in order. The market feed
uses a constant key. The two topics are not ordered against each other, so a client may
see an order's trades before its acceptance.

Each stream has its own contiguous sequence number, stamped by the matching service
([ADR-0009](adr/0009-engine-emits-facts-wire-is-a-projection.md)). The account counter is
shared by all users, so one user's events have gaps by design. Only a reader of the whole
topic can detect a lost event.

## Engine

### Order book

The order book matches by price-time priority. An incoming order matches the opposite side
while prices cross, and each fill executes at the resting price. A limit remainder rests,
and the book announces it from the branch that puts it into its level. The book is the
only place that decides whether an order rests. A market remainder never rests and is
announced as expired. The book returns its facts in the order things happened.

A user never trades with themselves. When an incoming order meets a resting order of the
same user, the incoming order's mode decides
([ADR-0017](adr/0017-self-trade-prevention-mode-travels-with-the-order.md)):

| Mode           | Resting order | Incoming order        |
|----------------|---------------|-----------------------|
| `CANCEL_MAKER` | cancelled     | keeps matching        |
| `CANCEL_TAKER` | stays         | its remainder expires |
| `CANCEL_BOTH`  | cancelled     | its remainder expires |

Resting orders are indexed by user and client order id. The index answers the duplicate
check and finds the order a cancel removes. The book also prices the executable part of a
market buy for the funds check. It has no clock, no sequence numbers and no knowledge of
the ledger or the wire.

### Ledger

The ledger holds an available and a reserved amount of cash and of tokens per user for
the single spot pair. It runs inside the single-writer hot path
([ADR-0001](adr/0001-ledger-in-hot-path.md)).

A buy reserves cash at its limit price, and a market buy at the price the book quotes. A
sell reserves tokens. A trade credits the receiving legs and takes the paying legs from
the reserved amounts. A buying taker gets back the price improvement on its limit. A cancel
releases the remainder's reservation, and so does an expiry. A deposit credits.

Reserving moves funds from available to reserved, and a release moves them back
([ADR-0015](adr/0015-reserved-in-wallet.md)). The reserved amount equals the remaining
quantity times the limit price over open orders; a test checks that equality, the engine
does not. A missing wallet reads as balance zero. A failed reservation changes nothing. A
release or settlement without a wallet, or one that drives an amount below zero, is a
bookkeeping bug and fail-stops the engine. Every mutation reports the user and asset it
touched, which the engine turns into balance changes. The ledger has no clock and emits
nothing itself.

Money is conserved per asset: available plus reserved amounts equal accepted deposits
after every command. No amount goes negative.

### Engine core and single-writer shell

The engine is a pure function of WAL records
([ADR-0013](adr/0013-engine-core-is-a-pure-function-of-wal-records.md)). It owns the book
the ledger and the order-id counter, and turns one record into the facts it produces. It
has no threads, no I/O, no clock and no sequence numbers. The record carries the
timestamp. An order gets its id when its funds are reserved, so a rejected place consumes
no id and never reaches the book. Live processing and recovery feed it the same records,
so they cannot diverge.

The order service is the shell around the engine. It owns a bounded queue, one writer
thread, the WAL and the source-offset watermark. A caller's future
completes once its command is durable and applied, and carries no result. Facts leave
only through the output port. A full queue blocks the submitter, so the matching service
stops polling until the writer catches up.

For each batch, the writer:

1. completes at once every command whose source offset is at or below the watermark;
2. samples one timestamp per command, then appends every command to the WAL, rejected
   places included ([ADR-0005](adr/0005-nsf-verdict-at-apply.md));
3. syncs the WAL once for the whole batch and advances the watermark;
4. applies each command through the engine, emits its facts in one call and completes its
   future.

A command is durable before it has any effect
([ADR-0002](adr/0002-single-writer-wal-before-match.md)). Any exception in the writer
fail-stops the engine and fails every queued future. The failed future is what stops the
matching service from committing offsets.

### Ports

| Port            | Role                                                                      |
|-----------------|---------------------------------------------------------------------------|
| `CommandLog`    | The WAL: append at a position, sync, replay from one, discard before one  |
| `EngineOutput`  | Receives one command's timestamp and facts per call, live and in recovery |
| `SnapshotStore` | Keeps the latest snapshot: save, load                                     |

Facts carry more than the wire needs, so reshaping an event does not touch the engine.
Production adapters live in the matching service; tests and benchmarks use in-memory ones.

### WAL format

The first byte is the record kind.

| Record  | Tag | Size | Layout                                                                                                               |
|---------|-----|------|----------------------------------------------------------------------------------------------------------------------|
| cancel  | 0   | 33B  | `[1B tag][8B sourceOffset][8B timestamp][8B clientOrderId][8B userId]`                                               |
| place   | 1   | 52B  | `[1B tag][8B sourceOffset][8B timestamp][8B userId][8B clientOrderId][1B side][8B price][1B market][8B qty][1B stp]` |
| deposit | 2   | 42B  | `[1B tag][8B sourceOffset][8B timestamp][8B userId][8B clientDepositId][1B asset][8B quantity]`                      |

Every record carries the Kafka offset of its command and the timestamp the writer sampled
for it. An unknown kind fails loud. The WAL file frames each record with a length and a
checksum, and replay stops at the first torn or corrupt frame. The journal is a directory
of segments, and each segment is named after the journal position of its first record. The
writer starts a new segment once the current one reaches its size limit. In the last
segment replay cuts the file at a bad frame, so the writer appends right after the last
good record and a partially written tail is harmless. A bad frame in an earlier segment
stops startup, because those records were synced. So does a segment that does not end
where the next one starts. The journal syncs once per batch by default. It can also sync
after every record, or never, which leaves durability to the operating system and exists
for measurement. A journal that never syncs can lose the end of an earlier segment in a
power loss, and startup then stops. A checkpoint deletes the segments that end before its
snapshot's position; the last segment always stays. An incompatible format change means
wiping the journal, since there is no production data to migrate
([resetting state](operations.md#resetting-state)).

## Matching service

The matching service consumes the single partition of the commands topic. It hands each
polled command to the order service and waits for every future of the poll. It then
flushes the producer and commits the offsets, so an offset is committed only after Kafka
has acknowledged its events. Commits are manual, the offset reset is earliest, and the
producer is idempotent.

The producer retries without a time limit, so an unavailable Kafka stalls the service and
loses nothing. An event Kafka refuses for good stops the service with a failure exit code
before the offset commit or a checkpoint. One request is in flight at a time and the first
refusal closes the producer, so no later event overtakes the refused one. The topic then
lacks only a tail, and recovery publishes it.

The feed translator maps facts to contract events and stamps each stream's sequence
numbers. It has no Kafka dependency. One producer sends both streams, so one flush covers
both topics.

| Fact             | Market feed    | Account stream                 |
|------------------|----------------|--------------------------------|
| `Matched`        | `TradeEvent`   | `OrderFilled` for maker, taker |
| `Rested`         | `OrderAdded`   |                                |
| `Cancelled`      | `OrderDeleted` | `OrderCancelled`               |
| `Expired`        |                | `OrderExpired`                 |
| `Accepted`       |                | `OrderAccepted`                |
| `Rejected`       |                | `OrderRejected`                |
| `CancelFailed`   |                | `CancelRejected`               |
| `Deposited`      |                | `DepositAccepted`              |
| `DepositFailed`  |                | `DepositRejected`              |
| `BalanceChanged` |                | `BalanceChanged`               |

The service owns everything the engine leaves out. It serves Prometheus metrics, among
them a counter of processed commands by type. That counter counts commands ingested, so a
duplicate dropped by the watermark still increments it. A heartbeat file signals container
liveness. The engine logs lifecycle events through the JDK platform logger and nothing per
command; the service supplies the logging backend and writes to standard output.

## Gateway

### Orders and auth

The gateway publishes place, cancel and deposit commands to the commands topic. Each
returns 202 before the command is durable. A place or deposit without a client id gets
a random one below 2^53, so it survives a JavaScript number. The response echoes the id,
so the caller can cancel an order or match a deposit to its outcome
([ADR-0014](adr/0014-deposits-carry-a-client-deposit-id-for-correlation-only.md)).
The gateway rejects a deposit above a fixed limit. Deposits are free, and the engine
relies on this limit to keep balances far from overflow.

Auth is stateless JWT with the user id as subject. Register, login, refresh and logout
are public. Order endpoints take the user id from the token, never from the body. Market
data paths are public by prefix, because the WebSocket handshake is a plain HTTP request.
The liveness and readiness probes are public. Metrics and full health sit on a
management port that nothing publishes.

Users, credentials and sessions live in TimescaleDB under Flyway
([ADR-0007](adr/0007-candles-from-trades-tape-in-timescaledb.md)). The schema is
validated at boot, so the gateway does not start without the database.

Every failure is an RFC 9457 problem detail, and validation failures add a list of field
errors. A 401 from security goes through the same handler. An unhandled exception becomes
a 500 without detail; its message is logged, never returned.

### Feed consumers

| Consumer           | Feed    | Group            | Offset reset | Sink                                         |
|--------------------|---------|------------------|--------------|----------------------------------------------|
| WebSocket fanout   | market  | one per instance | `latest`     | the event stream, one frame per event        |
| trades tape        | market  | one stable group | `earliest`   | the trades hypertable, one insert per poll   |
| account projection | account | one stable group | `earliest`   | the account tables, one transaction per poll |
| order book         | market  | none             | offset 0     | the in-memory book, then the book stream     |

The fanout is stateless, so a fresh instance wants only what happens from now on. The
tape and the account projection must hold every event exactly once across restarts, so
their groups are stable. Both retry a failed poll until it succeeds. A database outage
delays them and loses nothing, and consumer lag shows the stall. The fanout gives up on a
poll that keeps failing.

The order book has no durable copy and rebuilds from the whole topic on every start, so
the market topic keeps its whole history. It applies sequence numbers without a gap and
skips one it has already applied. A gap, or an event naming an order the book does not
hold, means the topic lost history. The book then stops on that poll, serves its last
state and logs the cause on every retry.

### Market data

The gateway serves two public WebSocket streams.

| Stream | Path                        | Frame                         |
|--------|-----------------------------|-------------------------------|
| events | `/marketdata/events/stream` | one per market event          |
| book   | `/marketdata/book/stream`   | the whole book, once per poll |

The event stream maps each event to a JSON frame of its own with a type discriminator.
The e2e test pins each frame's key set on the real WebSocket.

| Frame          | Fields beyond type, sequence number and timestamp           |
|----------------|-------------------------------------------------------------|
| `trade`        | maker order id, taker order id, taker side, price, quantity |
| `orderAdded`   | order id, side, price, quantity                             |
| `orderDeleted` | order id                                                    |

The book endpoint returns the price levels of each side, best first, with the sequence
number of the last event applied. A level carries its price and the summed quantity.

A book frame has the shape of the endpoint's response. The book is pushed after every
poll, including one it stopped on, so the stream always matches the endpoint. A new
connection receives nothing until the next poll. A client connects first, then reads the
endpoint, and keeps a book only when its sequence number is higher than the one it holds.

The WebSocket transport receives serialized frames and knows nothing of the contracts. A
failed send closes that session and the broadcast continues. A send blocks, so a slow
client delays every session behind it and the consumer that feeds the stream.

### Trades tape and candles

The tape stores trades only, idempotent on timestamp and sequence number. The offset is
committed after the insert, so a redelivered batch hits the key and changes nothing. This
is the at-least-once delivery with an idempotent sink that
[ADR-0006](adr/0006-recovery-republishes-unpublished-events.md) assumes of every
projection. A row carries both order ids and the taker side but no user ids, since the
tape is public.

Candles are a continuous aggregate over the tape, with open and close ordered by sequence
number. A query unions the raw tail above the materialization watermark, so it sees the
bucket being written. A refresh policy materializes the rest, including old trades
replayed after downtime. An empty bucket has no row. The candle endpoint takes a range in
epoch milliseconds and returns bucket starts in milliseconds.

### Account projection

The projection holds each user's balances, orders with their fills, and deposits. It
reads the account stream alone
([ADR-0011](adr/0011-private-stream-is-self-sufficient.md)). A balance is the pair the
ledger published, never recomputed from trades
([ADR-0015](adr/0015-reserved-in-wallet.md)).

| Event                        | Effect                                                |
|------------------------------|-------------------------------------------------------|
| balance change               | replaces the asset's available and reserved amounts   |
| deposit accepted or rejected | adds a deposit with that outcome                      |
| order accepted               | adds an open order as placed                          |
| order rejected               | adds a rejected order with its reason and no order id |
| order filled                 | adds a fill and raises the order's filled quantity    |
| order cancelled or expired   | closes the order and keeps its fills                  |
| cancel rejected              | nothing                                               |

An order is open, partially filled, filled, cancelled, expired or rejected. A partially
filled order is still in the book.

The projection covers every user on the stream, the crowd's bots included, and creates no
users. The crowd inserts its bots' user rows at startup, without credentials. An event of
a user without a row fails its poll, so the projection stalls for every user until that
row is added.

Every write is idempotent, as
[ADR-0006](adr/0006-recovery-republishes-unpublished-events.md) requires. A deposit, a
fill and a new order are keyed by user and sequence number, so a redelivered one changes
nothing. A balance and an order remember the sequence number of the last event applied
and ignore an older one. One poll is one transaction, committed before the offset.

The database is the projection's durable copy. A topic trimmed by retention cannot
rebuild it. Sequence numbers restart with an empty journal, and the projection then
ignores new events as old, so the journal and the database are
[reset together](operations.md#resetting-state).

| Endpoint                        | Returns                                             | Filters                    |
|---------------------------------|-----------------------------------------------------|----------------------------|
| `GET /account/balances`         | both assets, zero when the ledger never touched one |                            |
| `GET /account/orders`           | orders with their fills, newest first               | open only, client order id |
| `GET /account/orders/{orderId}` | one order by its engine order id, or 404            |                            |
| `GET /account/deposits`         | deposits, newest first                              | client deposit id          |

The user id comes from the token. A client id is a filter and returns a list. A client
order id is unique only among open orders, so one id can match an open order and a later
rejected duplicate ([ADR-0008](adr/0008-order-acknowledgements-and-client-order-id.md)).
A client deposit id is not unique at all
([ADR-0014](adr/0014-deposits-carry-a-client-deposit-id-for-correlation-only.md)). The
balances carry the highest sequence number applied, so a polling client can drop a stale
answer. Timestamps are epoch milliseconds. A list holds the newest 200 entries.

## Frontend

The UI is Vue 3 and TypeScript with Vite, Tailwind 4, shadcn-vue and lightweight-charts.
The market view loads candle history over REST, then extends the last bar from each trade
on the WebSocket. After a disconnect it reconnects and reloads history first, so the gap
fills.

The candle logic is a DOM-free module, because the chart library needs a real canvas and
fails under jsdom. It buckets trades on the same epoch grid as the database aggregate.
The two rules must agree, or the last bar disagrees with history after a reload. A trade
older than the last bar is ignored, since the chart rejects it. Prices render as raw
integers, because no minor-unit scale exists yet.

REST goes through one HTTP client whose default prefix the dev server proxies to the
gateway, so development needs no CORS. A 401 triggers one shared token refresh and a
retry. If the refresh fails, the UI clears the tokens and routes to login. Auth endpoints
are exempt, so a failed login shows its own 401. Problem details are decoded once into a
status, a message and field errors.

The auth forms validate with schemas that mirror the gateway's rules. Server field errors
land under the same inputs as local ones. Tokens live in local storage, and the user
counts as signed in while an access token is present. The gateway has no profile endpoint
yet, so the user menu shows a placeholder label.

The dev server and the gateway are different origins, and the gateway's WebSocket accepts
any origin.

## Bot crowd

The crowd has zero-intelligence traders only, Kafka mode only and no port abstraction
yet. A market maker is planned in the [thesis plan](thesis-plan.md#d-crowd). One
process runs one virtual thread per bot, sharing one idempotent producer.

Each bot first deposits enough cash and tokens that funds never run out. It then places
random limit orders around a mid price, sleeping a random interval between them. One
producer on one partition keeps the deposits ahead of the orders. Bots bypass the gateway
and JWT, so the crowd needs no database. Bot user ids start high enough never to collide
with registered users.

One seed is split per bot, so the same seed reproduces each bot's decisions regardless of
scheduling. The market is still not bit-reproducible, because timing on real threads is
not. Each bot numbers its orders from 1. It does not consume the account stream yet, so it
never knows which orders are open and never cancels.

## Durability and recovery

There are two durability layers ([ADR-0004](adr/0004-two-durability-layers.md)). The
Kafka log decouples producers from consumers and gives downstream consumers replay. The
WAL gives deterministic state reconstruction. The Kafka offset in every WAL record joins
them idempotently.

Kafka acknowledges a record before it reaches the disk, and each topic has one replica. A
power loss can therefore cut the tail of a topic, and the system does not recover from
that. Production needs three replicas on separate machines.

On startup the matching service reads the last sequence number of each feed topic from its
header. Recovery then replays the WAL through the same engine as live processing. It
rebuilds the book, the ledger, the order-id counter and the offset watermark before the
writer starts. Every replayed fact goes out again. The translator renumbers from the first
record and drops events at or below its stream's published watermark, only while recovering
([ADR-0006](adr/0006-recovery-republishes-unpublished-events.md)). The WAL carries the
timestamps, so the republished bytes equal what the crashed run would have sent. The
service flushes once, then seeks past the last offset in the WAL.

A checkpoint bounds replay
([ADR-0016](adr/0016-checkpoint-is-a-snapshot-taken-by-the-writer.md)). The writer takes it
between two batches, on an operator's HTTP request or once the journal has grown by the
checkpoint interval since the last attempt. It asks the output for its state and encodes that with the
book, the ledger, the order-id counter, the watermark and the journal position into one
checksummed snapshot. The snapshot store writes it under a temporary name, syncs it and
renames it. A failed checkpoint fails its request and the writer keeps matching. Recovery
loads the snapshot first and replays the journal from the snapshot's position, starting in
the segment that holds it. Earlier segments are not read. A snapshot that is
unreadable, or that covers more records than the journal holds, stops startup. The
translator continues both feeds from the sequence numbers in the snapshot and still drops
what the topics hold. A snapshot ahead of either topic stops startup.

This closes the crash window between the WAL sync and the producer flush. The watermark
check in the order service covers redelivery inside one process lifetime. Recovery
requires each feed topic to be an ordered prefix of its stream. That holds through a
constant key on the market feed, one partition per topic, unlimited retention on both
feed topics, an idempotent producer with one request in flight, and one publishing thread. Splitting either topic needs a new ADR. The ledger stays the authority
on money ([ADR-0001](adr/0001-ledger-in-hot-path.md)).

## Observability

Prometheus scrapes the matching service, the gateway and the crowd. The crowd counts the
commands it sends and the matching service counts the commands it processes, so the two
rates show whether the engine keeps up. Grafana renders an orders-per-second dashboard,
provisioned from files with a fixed datasource uid. The fixed uid keeps the dashboard
working across installs and resets.

## Limits and defaults

| What                       | Value                                                  |
|----------------------------|--------------------------------------------------------|
| Engine queue capacity      | 65 536 commands                                        |
| Metrics, checkpoint port   | 9400                                                   |
| Gateway management port    | 8081                                                   |
| Crowd metrics port         | 9401                                                   |
| Checkpoint interval        | 1 000 000 journal records, provisional                 |
| Heartbeat interval         | 5 s                                                    |
| Prometheus scrape interval | 15 s                                                   |
| Candle bucket              | 5 s                                                    |
| Candle refresh             | every 15 s, end offset 10 s, no start offset           |
| Candle query range         | default the last hour, at most 24 h, start before end  |
| Default self-trade mode    | `CANCEL_MAKER`, set by the gateway                     |
| Generated client order id  | below 2^53                                             |
| WebSocket reconnect delay  | 2 s                                                    |
| Largest deposit            | 1 000 000 000 units of either asset, gateway only      |
| Bot deposit                | 1 000 000 000 quote, 1 000 000 base                    |
| Bot order                  | quantity 1 to 10, price within the band around the mid |
| Bot sleep between orders   | 50 to 500 ms                                           |
| First bot user id          | 1 000 000                                              |

Crowd settings and their defaults are in [operations.md](operations.md).
