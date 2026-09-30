# Architecture

How the exchange is put together: module boundaries, the order path, wire formats, the
single-writer engine, and durability/recovery. For how to *run* it, see
[operations.md](operations.md); for *why* the load-bearing decisions were made, see the
[ADRs](adr/).

## System flow

```
gateway (:app) · bot crowd (:agent-crowd)
  → Kafka orders.commands
  → matching-service  [decode → OrderService (WAL → match/ledger) → events]
  → Kafka market.events   (public L3 feed) → gateway ┬→ /marketdata WebSocket               ┐
                                                     └→ trades hypertable (TimescaleDB)     ├→ :frontend
                                                        → candles_5s → GET /marketdata/candles┘
  → Kafka account.events  (private account events, keyed by userId; no consumer yet)
```

The layering rule: the pure engine never touches Kafka or Spring. `:contracts` defines the
wire, `:engine` is framework-free Java behind two ports, and the services adapt it to
Kafka/HTTP.

## Modules

| Module              | Language                        | Role                                                                                                                                                                 |
|---------------------|---------------------------------|----------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `:contracts`        | Java                            | Wire truth: shared types + the two Kafka codecs                                                                                                                      |
| `:engine`           | Java (`java-library`)           | Matching core: order book, single-writer service, WAL codec                                                                                                          |
| `:matching-service` | Kotlin (application)            | Hosts the engine off Kafka; owns metrics                                                                                                                             |
| `:app`              | Kotlin + Spring Boot 4          | Gateway: REST + JWT in, WebSocket market data out, trades tape + candle history in TimescaleDB                                                                       |
| `:agent-crowd`      | Kotlin (application)            | Bot crowd: seeded zero-intelligence traders producing straight to Kafka                                                                                              |
| `:frontend`         | Vue 3 + TypeScript (Vite, pnpm) | Trading UI: candlestick chart from candle history + the raw trade WebSocket. `node-gradle` drives pnpm so `./gradlew build` covers it. Not yet served by the gateway |
| `:benchmark`        | Java + JMH                      | Engine measurement harnesses ([benchmarking.md](benchmarking.md))                                                                                                    |
| `:e2e`              | Kotlin (tests only)             | Full-stack test: Testcontainers Kafka + TimescaleDB, gateway + runner in-process                                                                                     |

Dependency rules: `:engine` depends on `:contracts` via `api` (not `implementation`)
because contract types appear in the engine's public API (`OrderCommand` in
`OrderService.submit`, `Side`/`Asset` in the facts). The
services depend on `:engine`/`:contracts`; nothing depends on the services.

## `:contracts` — the wire

All Kafka topics carry raw `byte[]` values keyed by `String`; there is no JSON/Avro on
the wire. The fixed-width codecs are the long-term format, not a stopgap (protobuf was
struck from the plan). Root package holds the shared
types (`Side`, `Liquidity` (`MAKER` / `TAKER`), `Asset` (`QUOTE` = cash / `BASE` = the traded
token, 1 byte on the wire), `RejectReason`, `Topics` with `orders.commands` /
`market.events` / `account.events`); the codecs live in per-direction subpackages:

**`contracts.command`** — sealed `OrderCommand` (`PlaceOrderCommand`,
`CancelOrderCommand`, `DepositCommand`) + `CommandCodec` for the `orders.commands` topic.
Fixed-width, first byte is the type tag:

| Command | Type | Size | Layout                                                                        |
|---------|------|------|-------------------------------------------------------------------------------|
| place   | 0    | 35B  | `[1B type][8B userId][8B clientOrderId][1B side][8B price][1B market][8B qty]` |
| cancel  | 1    | 17B  | `[1B type][8B userId][8B clientOrderId]`                                      |
| deposit | 2    | 18B  | `[1B type][8B userId][1B asset][8B quantity]`                                 |

`clientOrderId` is chosen by the client and addresses the order for its whole life:
the engine rejects a place whose id is already open for that user, and cancels name the
order by it ([ADR-0008](adr/0008-order-acknowledgements-and-client-order-id.md)).

**`contracts.event`** — sealed `MarketEvent` (`TradeEvent`, `OrderAdded`, `OrderDeleted`;
all carry `seq()` and `timestamp()`) + `MarketEventCodec` for the `market.events` topic —
the **public, anonymous market-by-order (L3) feed**
([ADR-0010](adr/0010-public-feed-is-anonymous-market-by-order.md)): order ids, never user
ids. 17B header `[8B seq][8B timestamp][1B type]`, then the body (side as in the command
codec, SELL=0 / BUY=1):

| Event          | Type | Total | Body                                                                   |
|----------------|------|-------|------------------------------------------------------------------------|
| `TradeEvent`   | 0    | 50B   | `[8B makerOrderId][8B takerOrderId][1B takerSide][8B price][8B qty]`   |
| `OrderDeleted` | 1    | 25B   | `[8B orderId]` — successful cancels only                               |
| `OrderAdded`   | 2    | 42B   | `[8B orderId][1B side][8B price][8B qty]` — the remainder that rested  |

`OrderAdded` follows the trades of the same command. A consumer reading from the start
rebuilds the book with three rules: `OrderAdded` → put, `TradeEvent` → reduce
`makerOrderId` (drop at 0), `OrderDeleted` → remove. The taker's lifecycle is not
published (ITCH-style); `takerOrderId` groups a sweep and links it to a later
`OrderAdded`.

Alongside `MarketEvent` sits the sealed `AccountEvent` (`seq()`, `timestamp()`,
`userId()`) + `AccountEventCodec` for the `account.events` topic — the **private**
per-user stream, deliberately separate from the public market feed. Same 17B header, then
a body whose size depends on the type:

| Event            | Type | Total | Body                                                                                 |
|------------------|------|-------|--------------------------------------------------------------------------------------|
| deposit accepted | 0    | 34B   | `[8B userId][1B asset][8B quantity]`                                                 |
| deposit rejected | 1    | 34B   | `[8B userId][1B asset][8B quantity]`                                                 |
| order rejected   | 2    | 34B   | `[8B userId][8B clientOrderId][1B reason]`                                           |
| order accepted   | 3    | 59B   | `[8B userId][8B clientOrderId][8B orderId][1B side][8B price][1B market][8B qty]`    |
| cancel rejected  | 4    | 33B   | `[8B userId][8B clientOrderId]`                                                      |
| order filled     | 5    | 59B   | `[8B userId][8B clientOrderId][8B orderId][1B side][1B liquidity][8B price][8B qty]` |
| order cancelled  | 6    | 49B   | `[8B userId][8B clientOrderId][8B orderId][8B cancelledQty]`                         |
| order expired    | 7    | 49B   | `[8B userId][8B clientOrderId][8B orderId][8B expiredQty]`                           |
| balance changed  | 8    | 34B   | `[8B userId][1B asset][8B balance]`                                                  |

The private stream is sufficient on its own: a client understands its events from
`account.events` alone, joining only its own events, never the public feed
([ADR-0011](adr/0011-private-stream-is-self-sufficient.md)). Every place ends in exactly
one `OrderAccepted` (the whole order as placed: engine-assigned `orderId`, side, price,
market flag, quantity) or `OrderRejected` (`INVALID_ORDER` for a malformed order —
`qty <= 0`, a limit `price <= 0` or a limit `price × qty` overflowing — checked first,
then `DUPLICATE_CLIENT_ORDER_ID` for an id that is still open, then `NSF` for
insufficient funds, including a market buy the book prices beyond `long`). A cancel of an id that is not
open yields a private `CancelRejected` and nothing on the public feed; a successful one
yields a private `OrderCancelled` next to the public `OrderDeleted`. Every match yields
one `OrderFilled` per party, maker first, carrying the party's own ids, side, the
`MAKER`/`TAKER` flag, price and quantity — no counterparty and no remaining quantity
(the owner derives it from its `OrderAccepted` and its fills). A market order is IOC: its
unfilled remainder yields `OrderExpired` (the whole quantity when nothing filled), so
accepted = Σ fills + expired ([ADR-0012](adr/0012-market-orders-expire-and-balances-are-published.md)).
Deposits echo their quantity. `BalanceChanged` carries the available balance of one
asset after the command: one per touched `(userId, asset)` per command, after all of that
command's other events, in first-touch order; reserved funds are not on the wire (the
owner derives them from its open orders). Records are keyed
by `userId` (per-user ordering via the default partitioner), where `market.events` uses a
constant key; the two topics are not ordered relative to each other, so a client may see
an order's trades before its `OrderAccepted`.
`MarketEvent.seq` and `AccountEvent.seq` are output sequence numbers, contiguous per
stream and independent of each other; `FeedTranslator` in the matching-service stamps
them ([ADR-0009](adr/0009-engine-emits-facts-wire-is-a-projection.md)). The account
counter is shared by all users, so one user's events have gaps by design; only a reader
of the whole topic can detect a lost event.

Changing a record's fields means changing the corresponding codec's byte layout in
lockstep; codec round-trips are covered by `CommandCodecTest` / `MarketEventCodecTest` /
`AccountEventCodecTest`.

## `:engine` — the matching core

### OrderBook (`domain/`)

Price-time-priority limit order book: two `NavigableMap<Long, Deque<Order>>` (`TreeMap`,
bids reverse-ordered). `submit(Order)` matches against the opposite side while prices
cross, returns one `Matched` fact per fill at the resting price (both order ids, both
user ids, both client order ids, the taker's side), and rests any remainder, announcing it with a `Rested` fact
from the very branch that puts it into its level — the book is the only place that
decides whether an order rests
([ADR-0010](adr/0010-public-feed-is-anonymous-market-by-order.md)); `submit` returns
`List<Fact>` in the order things happened. Market orders never rest: an unfilled
remainder is announced by an `Expired` fact from the branch opposite to `Rested`
([ADR-0012](adr/0012-market-orders-expire-and-balances-are-published.md)). Resting orders are also
indexed by `(userId, clientOrderId)`: an order enters the index when it rests and leaves
it on a full fill or a cancel, which is what `isOpen(userId, clientOrderId)` answers for
the duplicate check. `cancel(userId, clientOrderId)` looks the order up there and removes
it from its price level; it returns the removed `Order` (what the ledger release is
computed from), or `null` when the id is not open.
`calculateMarketOrderValue(qty)` walks the asks and prices the executable part of a
market buy (overflow → `-1`, treated as unaffordable); it is a read-only query, the book
knows nothing about the ledger.

The book has no clock, no `seq` and no knowledge of the wire: it returns facts, and
`seq`/`timestamp` are stamped downstream ([ADR-0009](adr/0009-engine-emits-facts-wire-is-a-projection.md)).
In production only the single writer thread calls it.

### Engine and OrderService (`application/`) — a pure core in a single-writer shell

The application layer is split in two ([ADR-0013](adr/0013-engine-core-is-a-pure-function-of-wal-records.md)):

- **`Engine`** — the exchange itself: owns `OrderBook` and `Ledger` and exposes one
  method, `List<Fact> apply(WalRecord)`. No threads, no I/O, no clock, no `seq`: the
  record already carries the command's timestamp and, for a place, its order id. Live
  processing and recovery feed it the same type, so they cannot drift apart, and tests
  can drive it synchronously.
- **`OrderService`** — the shell around it: queue, writer thread, WAL append, group
  commit, the source-offset watermark, the order-id counter and the callers' futures.

Callers hand commands to `OrderService` and get a `CompletableFuture<Void>` back — a
pure completion barrier ("durable and applied"), not a result carrier; facts travel
through the `EngineOutput` port, and exceptional completion is what stops `MatchingRunner` from
committing offsets after a writer failure:

- `submit(cmd, sourceOffset)` — blocking `queue.put` onto a bounded
  `ArrayBlockingQueue` (capacity 65 536).
- `submitOffer(cmd, sourceOffset)` — non-blocking `queue.offer`; a full queue fails the
  future with `EngineOverloadedException`. (Exists for load-shedding; **not yet wired**
  into `MatchingRunner`, which still uses blocking `submit`.)

One `matching-writer` thread drains batches and, per batch:

1. **Dedup** — any job whose `sourceOffset <= watermark` completes immediately
   (idempotent re-apply after seek/restart).
2. **WAL append** — every surviving command becomes a `WalRecord`, is encoded (`WalCodec`) and appended to the
   `CommandLog`, unconditionally — including places that will fail the funds check
   ([ADR-0005](adr/0005-nsf-verdict-at-apply.md)). Order ids are assigned here, before
   logging, so replay reproduces them; so is the command's timestamp (one clock sample
   per command, handed to `EngineOutput` with every fact the command produces), so
   replay reproduces those too.
3. **`sync()`** — one fsync per batch (group commit), then the source-offset watermark
   advances.
4. **Apply + publish** — only now does each command take effect, through
   `Engine.apply(record)` (also used by `recover()`): a malformed place is rejected
   (`INVALID_ORDER`), then one whose `clientOrderId` is already open
   (`DUPLICATE_CLIENT_ORDER_ID`); otherwise it reserves funds (BUY: `price ×
   qty` cash, market BUY priced from the book; SELL: `qty` of the token) — on failure
   the command yields a `Rejected` fact and the book is never touched; on success it
   yields `Accepted` (the order as placed), the order hits the book, each `Matched` fill
   settles both legs (plus a price-improvement release for a taker-buyer's limit), a
   market sell's `Expired` remainder is released; a cancel releases the remainder's
   reservation and yields `Cancelled` (or `CancelFailed` when the id is not open); a
   deposit credits the ledger (`Deposited` / `DepositFailed`). Every successful command
   ends with one `BalanceChanged` per `(userId, asset)` it touched. The command's facts go
   out in one `EngineOutput.emit(timestamp, facts)` call, then the caller's future
   completes.

WAL-before-match is the core invariant: a command is durable before it can have any
effect, so replaying the WAL rebuilds the exact book state. Any exception in the writer
loop fail-stops the engine (`running = false`) and completes all queued futures
exceptionally.

### Ports (`ports/`)

- `CommandLog` — `append(byte[])`, `sync()`, `replay(Consumer<byte[]>)`. The WAL.
- `EngineOutput` — `emit(long timestamp, List<Fact> facts)`, one call per applied
  command (live and during `recover()`). The engine's only output; facts
  (`engine.fact`: `Deposited`, `DepositFailed`, `Accepted`, `Rejected`, `Matched`,
  `Rested`, `Expired`, `Cancelled`, `CancelFailed`, `BalanceChanged`) are immutable and carry more than the wire needs, so
  reshaping the events does not touch the engine.

Production adapters live in `:matching-service`; tests and benchmarks plug in in-memory
ones.

### WAL format (`wire/`)

`WalRecord` is a sealed tagged union (`PlaceRecord`, `CancelRecord`, `DepositRecord`)
encoded by `WalCodec`; the leading byte is the record kind:

| Record  | Tag | Size | Layout                                                                                                              |
|---------|-----|------|---------------------------------------------------------------------------------------------------------------------|
| cancel  | 0   | 33B  | `[1B tag][8B sourceOffset][8B timestamp][8B clientOrderId][8B userId]`                                              |
| place   | 1   | 59B  | `[1B tag][8B sourceOffset][8B timestamp][8B id][8B userId][8B clientOrderId][1B side][8B price][1B market][8B qty]` |
| deposit | 2   | 34B  | `[1B tag][8B sourceOffset][8B timestamp][8B userId][1B asset][8B quantity]`                                         |

The timestamp field was added in place (same tags, 8 bytes longer), so journals written
before it are not readable — there is no production data to migrate, wipe the volume.
Unknown kinds fail loud (`unsupported WAL record kind`); upgrading across an
incompatible format change means wiping the journal volume
(`docker compose -f devops/docker-compose.yml down -v`).

Every record carries the Kafka offset of the command it came from and the timestamp the
writer sampled for it at append time — see
[Durability and recovery](#durability-and-recovery).

### Ledger

The ledger (per [ADR-0001](adr/0001-ledger-in-hot-path.md): balances in the
single-writer hot path; design history in [ledger-design.md](ledger-design.md)) is
complete inside the engine: deposits, reservations on place, settlement on trade,
releases on cancel, NSF rejections — all crash-safe through the shared apply path.

`Ledger` holds `HashMap<Long, Wallet>` (`Wallet` = `cash` + `asset` balance, one spot
pair); like `OrderBook` it has no clock and no `seq`, and it emits nothing — `deposit`
returns `boolean` and `Engine` turns the outcome into a fact. Every mutating method
takes a `TouchedBalances` collector, created by `Engine` for one command, which
records each `(userId, asset)` once in first-touch order (zero amounts are not recorded);
the engine turns it into `BalanceChanged` facts, so the compiler makes every mutation
report what it touched while the ledger itself stays stateless beyond balances.
A missing wallet is a zero balance: reserving `0` succeeds without creating one (a market
buy into empty asks), and a failed reservation creates nothing.
Reservations are **implicit**: `reserveCash/reserveAsset` subtract from the balance
(returning `false` — never throwing — on insufficient or negative amounts),
`releaseCash/releaseAsset` add back (they and `settle` fail loud with
`IllegalStateException` when the wallet is missing — a release without a reservation is a
bookkeeping bug, so the engine fail-stops), and `settle(buyer, seller, price, qty)` credits
only the receiving legs (the paying legs were taken at reserve time). There is no
`reserved` field — the book itself is the reservation registry (design decision L3):
the reserved amount is derivable as `remaining × limit` over open orders. Tests
therefore verify by exact balance arithmetic per scenario; a generic cross-system
conservation property (`Σ balances + Σ book reservations = Σ accepted deposits`) is the
planned property-test oracle (see `docs/testing.md` backlog).

Deterministic rejections (`DepositRejected` for `quantity <= 0`/overflow,
`OrderRejected` for invalid/duplicate/NSF) mean replay decides identically —
[ADR-0005](adr/0005-nsf-verdict-at-apply.md) covers why rejected places still reach the
WAL. Outside the engine the flow is not reachable yet: no gateway endpoint produces
`DepositCommand`s and nothing consumes `account.events` (tests seed balances by
producing deposits directly).

## `:matching-service` — hosting the engine

`MatchingRunner` (start/stop lifecycle, integration-testable; `MatchingService.main()` is
a thin wrapper) runs a hand-written consume loop:

```
poll orders.commands (partition 0) → CommandCodec.decode → orderService.submit(cmd, offset)
  → join all futures → producer.flush() → consumer.commitSync()
```

The consumer `assign`s partition 0 explicitly (single-partition topic assumption), uses
manual commits, `auto.offset.reset=earliest`, and an idempotent producer. Before the
engine is built, `KafkaFeedWatermark` reads the last record of `market.events` and of
`account.events` (partition 0, `seq` from the first 8 header bytes, no decoding) and hands
the two watermarks to `FeedTranslator`; `OrderService.recover()` emits every fact of the
journal and the translator drops the events at or below the watermarks (only while
recovering — the runner calls `translator.recovered()` once the engine is built, and
live events are never dropped)
([ADR-0006](adr/0006-recovery-republishes-unpublished-events.md),
[ADR-0009](adr/0009-engine-emits-facts-wire-is-a-projection.md)); the runner flushes
once, then seeks to `lastSourceOffset() + 1` from the recovered WAL.

Adapters: `FileCommandLog` (the WAL — each record framed as
`[4B length][4B crc32][payload]`; replay stops at the first torn or corrupt frame, which
makes a partially written tail harmless), `FeedTranslator` and `KafkaEngineOutput`.
`FeedTranslator` is pure (no Kafka): it maps facts to contract events — `Matched` →
`TradeEvent` on the market stream plus two `OrderFilled` (maker, then taker) on the
account stream, `Rested` → `OrderAdded`, `Cancelled` → `OrderDeleted` plus a private
`OrderCancelled`, `Expired` → private `OrderExpired`; `Deposited`, `DepositFailed`,
`Accepted`, `Rejected`, `CancelFailed`, `BalanceChanged` → the remaining account events — and
stamps `seq` per stream, contiguously, from its own two counters. `KafkaEngineOutput`
implements the engine's `EngineOutput`: translate, encode, send market events to
`market.events` (constant key) and account events to `account.events` (keyed by
`userId`), on one producer, so the existing `flush()`-before-commit covers both topics.
`InMemoryCommandLog` exists for tests.

The runner also owns everything the engine deliberately doesn't: a
`PrometheusMeterRegistry` (common tag `application=matching-service`), the
`exchange.commands.processed` counter (tagged `type=place|cancel|deposit`), JVM-GC and
Kafka-client binders, a bare `com.sun.net.httpserver.HttpServer` serving `/metrics` on
`metricsPort` (9400 in production, `null` in tests to skip the server), and a `/tmp/alive`
heartbeat touch every 5s when a heartbeat path is configured (container liveness).

## `:app` — the gateway

Package root is `com.dawidpawliczek.app`; source directories under
`src/main/kotlin/com/dawidpawliczek/app/` mirror it (as do the tests).

- **Orders** (`order/`, hexagonal: `adapter/inbound|outbound`, `application/port|service`):
  `OrderController` (`POST /order`, `DELETE /order/{clientOrderId}`) validates and hands to
  `PlaceOrderService`, which publishes via `KafkaOrderCommandPublisher`
  (`CommandCodec.encode` → `orders.commands`). `POST /order` returns 202 *before* the
  command is durable — an "acknowledged after durable" path is planned (thesis decision
  D10). The request's `clientOrderId` is optional; when absent `ClientOrderIds` draws a
  random one below 2^53 (so it survives a JavaScript `number`), and the 202 body echoes
  it as `{clientOrderId}` so the caller can match `account.events` and cancel.
- **Auth** (`auth/`): stateless JWT (Spring Security, HS256, `subject = userId`).
  `POST /auth/credentials/register|login` and `/auth/session/refresh|logout` are public
  and return access+refresh tokens; order endpoints require `Authorization: Bearer` and
  take `userId` from the token, never the body. `/marketdata/**` and `/actuator/**` are
  public — the pattern must stay a prefix match, because the WebSocket handshake for
  `/marketdata` is a plain HTTP GET that the filter chain sees. Users/credentials/sessions
  live in Postgres via Flyway (`db/migration/V1__init.sql`, `ddl-auto: validate`) — the
  gateway won't boot without a reachable database. The database is TimescaleDB
  ([ADR-0007](adr/0007-candles-from-trades-tape-in-timescaledb.md)); `V1` creates the
  extension and runs outside a transaction (`V1__init.sql.conf`) because a continuous
  aggregate cannot be created inside one.
- **Errors** (`error/`): every failure is an RFC 9457 `ProblemDetail`
  (`application/problem+json`; `status`/`title`/`detail`, validation adds an `errors`
  list of `{field, message}`), produced by one `ApiExceptionHandler`
  (`ResponseEntityExceptionHandler` subclass). Security's 401 goes through the same
  advice: the authentication entry point hands the exception to the MVC
  `HandlerExceptionResolver` instead of `sendError`, so there is no `/error` dispatch and no
  `ErrorAttributes` override. Unhandled exceptions become a 500 with no `detail` — the
  message is logged, never returned.
- **Market data** (`marketData/`, hexagonal like `order/`): two independent consumers of
  `market.events` — one fans out to the `/marketdata` WebSocket, one appends to the
  `trades` hypertable that backs `GET /marketdata/candles`. See below.

### Market data (`marketData/`)

Two ports, deliberately asymmetric: `BroadcastMarketData` (inbound, implemented by the
application, called by the Kafka adapter, takes a `MarketEvent`) and
`MarketDataBroadcaster` (outbound, implemented by the WebSocket adapter, takes an
already-serialized `String`). Serialization is the application's job, transport is the
adapter's — the broadcaster knows nothing about `:contracts`. The application does not
hand contract records to Jackson: `MarketFrame.of(event)` maps each event to a
gateway-owned frame with a `type` discriminator, so the public JSON is explicit; the
e2e test pins each frame's exact key set on the real WebSocket:

```json
{"type":"trade","seq":7,"timestamp":…,"makerOrderId":1,"takerOrderId":2,"takerSide":"BUY","price":100,"quantity":5}
{"type":"orderAdded","seq":8,"timestamp":…,"orderId":3,"side":"SELL","price":101,"quantity":4}
{"type":"orderDeleted","seq":9,"timestamp":…,"orderId":3}
```

`WebSocketConfig` declares the single `WebSocketBroadcaster` as a `@Bean`
(`marketDataBroadcaster`; the class carries no `@Component`) and maps it to `/marketdata`.
`WebSocketSession.sendMessage` is not thread-safe and the loop has no per-session error
handling yet — a dead client aborts the rest of the broadcast.

| Consumer                    | Group                                  | Offset reset | Sink                                                            |
|-----------------------------|----------------------------------------|--------------|-----------------------------------------------------------------|
| `KafkaMarketFeedSubscriber` | `gateway-${HOSTNAME:uuid}` (ephemeral) | `latest`     | `/marketdata` WebSocket: one typed JSON frame per market event  |
| `KafkaTradeTapeSubscriber`  | `gateway-trades` (stable)              | `earliest`   | `trades` hypertable, one batch insert per poll                  |

The two group ids encode the difference in intent. The raw feed is stateless fan-out: a
fresh instance wants only what happens from now on, so the group is per-instance and
discarded. The tape must contain every trade exactly once across restarts, so its group
is stable and `earliest` only applies the first time it runs.

### Trades tape and candles ([ADR-0007](adr/0007-candles-from-trades-tape-in-timescaledb.md))

`KafkaTradeTapeSubscriber` is a batch listener: one `poll()` becomes one
`RecordTrades.record(events)` call, `TradeTapeService` keeps the `TradeEvent`s (added and
deleted orders are not part of the tape) and `JdbcTradeStore` writes them with a single
`JdbcTemplate.batchUpdate` — `INSERT ... ON CONFLICT DO NOTHING` on the primary key
`(ts, seq)`. The offset is committed after the listener returns (default `AckMode.BATCH`),
so a crash between insert and commit redelivers a batch the key already rejects:
at-least-once delivery plus an idempotent sink is the "exactly-once effect" ADR-0006
assumes of every projection. `ts` is `event.timestamp` as `TIMESTAMPTZ`; the row also
carries both order ids and the taker's side (`taker_side`, `BUY`/`SELL`) — no user ids,
the tape is public data — so the table is the raw tape for later analysis.

Candles are not stored, they are the continuous aggregate `candles_5s` in `V1__init.sql`:
`time_bucket('5 seconds', ts)`, `first(price, seq)` / `last(price, seq)` for open/close,
`sum(quantity)` as `volume`, `sum(quantity * price)` as `quote_volume`, `count(*)` as
`trade_count`. Real-time aggregation is on (`materialized_only = false`), so a query sees
the bucket still being written by unioning the raw tail above the materialization
watermark; the refresh policy (`start_offset` NULL, `end_offset` 10 s, every 15 s)
materializes everything else, including old trades replayed after downtime. Empty
buckets simply do not exist as rows.

`GET /marketdata/candles?from&to` (epoch millis, both optional: default the last hour,
at most 24 hours, `from < to` or 400) runs `JdbcCandleRepository`'s range select on the
view (`JdbcClient`, no JPA entity — a view has nothing for `ddl-auto: validate` to check)
and returns `Candle` rows with `bucketStart` in **milliseconds**. `CandleHistoryTest`
pins the aggregate's arithmetic and the idempotent insert against the real container.

## `:frontend` — the trading UI

Vue 3 + TypeScript on Vite 8, pnpm, Tailwind 4, `lightweight-charts` 5 for the chart.
Gradle's `node-gradle` plugin downloads Node/pnpm and runs `vue-tsc` + `vite build` into
`frontend/build/dist`, so `./gradlew build` type-checks and builds the UI in CI; day-to-day
work is `cd frontend && pnpm dev`, or `./gradlew :frontend:pnpmDev` to run the same Vite
server through Gradle's downloaded Node.

The UI kit is shadcn-vue on reka-ui, vendored under `src/shared/ui/` (button, card, input,
label, dropdown-menu). `layout/AppLayout.vue` wraps routed views with `AppNavbar.vue`;
when signed in, the navbar's profile icon opens `layout/UserMenu.vue`, a reka-ui
`DropdownMenu` (click-outside, Escape and keyboard navigation come from the library) with a
`User` placeholder label and Sign out. The label stays a placeholder because the store holds
only tokens and the gateway has no `/me`; it fills in once a profile endpoint or the balance
projection lands.

Tailwind 4 is wired through the `@tailwindcss/vite` plugin, whose entry point is a CSS
file, not a config file — `src/assets/main.css` holds `@import "tailwindcss";` and
`main.ts` imports it. There is no `tailwind.config.js` (v4 configures the theme in CSS).

`App.vue` is only a `<RouterView>` shell; `vue-router` maps `/` to
`src/marketdata/MarketView.vue` and `/login`, `/register` to the auth views.
`MarketView.vue` keeps only wiring: create the chart in `onMounted`, load candle history
over REST into `series.setData()`, then open the raw `/marketdata` WebSocket and extend
the last bar from each trade; reconnect after 2s unless unmounted (reloading history
first, so the gap is filled), `chart.remove()` in `onUnmounted`. The chart instance lives
in a `shallowRef` — a deep `ref` would proxy the library's internal canvases.

REST goes through one axios instance (`src/shared/http.ts`) with `baseURL` from
`VITE_API_URL`, defaulting to `/api`, which the Vite dev server proxies to
`localhost:8080` with the prefix stripped — so the browser never needs CORS in
development. The request interceptor attaches the access token from `localStorage`; the
response interceptor turns a 401 into one refresh (`/auth/session/refresh`, deduplicated
across concurrent requests) and a retry, then clears the tokens and routes to `/login` if
the refresh fails. Auth endpoints themselves are exempt, so a failed login surfaces its own
401 instead of triggering a refresh. Errors are decoded once, in
`src/shared/apiError.ts`: a gateway `ProblemDetail` becomes `{status, message, fields}` —
`message` from `detail` (falling back to `title`), `fields` from the validation `errors`
list keyed by field — and anything without a response becomes a network error.
`safeRequest` wraps an axios call into a `Result` so the auth store never throws.

The auth pages share `AuthForm.vue` and the `useAuthForm` composable: zod schemas in
`src/auth/validation.ts` mirror the gateway's rules (login checks presence only,
registration also enforces the 8–72 password length), and server field errors land under
the same inputs as local ones. Tokens live in `localStorage` via `useLocalStorage`
(`src/auth/store.ts`, Pinia); `isAuthenticated` is derived from the presence of the access
token — there is no `/me` endpoint yet.

The conversion itself is `src/marketdata/candles.ts`, deliberately a plain module with no
DOM: `lightweight-charts` needs a real canvas and throws under jsdom, so keeping the logic
out of the component is what makes it testable. `toBar` maps a history row
(`bucketStart` **milliseconds** → `UTCTimestamp` **seconds**, floored) and `applyTrade`
is the client-side half of the candle definition: it buckets a trade's `timestamp` on the
same epoch grid as `time_bucket('5 seconds')`, extends the open bar when the trade lands
in it, opens a new one when it crosses the boundary, and returns the current bar untouched
for a trade older than it — `series.update()` throws on a bar older than the last one.
`isTrade` tells trade frames from cancel frames, which share the socket and carry no type
discriminator. The two halves must agree: a drifted rule shows as a last bar that
disagrees with history after a reload.

Prices render as raw integers (`precision: 0`) because no minor-unit scale has been fixed
anywhere in the system yet; when one is, this becomes `precision: 2, minMove: 0.01` plus a
divide in the mapper.

The WebSocket host defaults to `ws://localhost:8080` and is overridable with `VITE_WS_URL`,
since the dev server (5173) and the gateway (8080) are different origins.
`setAllowedOrigins("*")` on both handlers is what lets that handshake through.

## `:agent-crowd` — the bot crowd

The algorithmic crowd from the thesis plan (D11: one process, virtual threads, ABIDES
proportions; D12: same port for Kafka and in-process modes). What exists is the first
cut — zero-intelligence traders only, Kafka mode only, no port abstraction yet.

`AgentCrowd.kt` (`main`) spawns `BOT_COUNT` `ZeroIntelligenceBot`s, one virtual thread
each, sharing a single idempotent `KafkaProducer`. A bot first funds itself with two
`DepositCommand`s (1 000 000 000 QUOTE, 1 000 000 BASE — large enough that NSF never
fires) and then loops: random limit order (side 50/50, price uniform in
`[MID_PRICE − PRICE_BAND, MID_PRICE + PRICE_BAND]`, quantity 1–10), sleep 50–500 ms.
Deposits land before the bot's orders because one producer on one partition preserves
order. Records are unkeyed, like the gateway's. Bot `userId`s start at 1 000 000 so they
never collide with users registered through the gateway — the crowd bypasses the gateway
and JWT altogether, so it needs no Postgres.

Determinism: `SEED` seeds one `SplittableRandom`; each bot gets its own `split()`, so
the same seed reproduces the same per-bot decision sequence regardless of scheduling.
(The resulting market is still not bit-reproducible — inter-arrival timing on real
threads is not.)

Each bot numbers its orders with its own `clientOrderId` counter starting at 1, which is
all it needs to cancel them (`CancelOrderCommand` addresses orders by `clientOrderId`,
[ADR-0008](adr/0008-order-acknowledgements-and-client-order-id.md)). Missing before a
market maker: the crowd does not consume `account.events` yet, so it doesn't know which
of its orders are still open (`OrderAccepted`/`OrderRejected`, trades) and never
cancels.

## Durability and recovery

Two deliberate durability layers ([ADR-0004](adr/0004-two-durability-layers.md)): the
Kafka log decouples producers/consumers and gives replay to downstream consumers; the
engine's own WAL gives deterministic single-threaded state reconstruction. The Kafka
offset stored in every WAL record stitches them together idempotently.

On startup `OrderService.recover()` replays the WAL in order through the **same
`Engine.apply` as live processing** — re-running each place's reserve/match/settle (reproducing
NSF rejections, [ADR-0005](adr/0005-nsf-verdict-at-apply.md)), each cancel's release,
and each deposit — rebuilding book, ledger, id counter, and the source-offset watermark
*before* the writer thread starts. Every replayed command's facts go out through
`EngineOutput`; `FeedTranslator` renumbers them from the first WAL record, compares
each event against the published-`seq` watermark of its stream that the runner read
from Kafka, and republishes only what is above it
([ADR-0006](adr/0006-recovery-republishes-unpublished-events.md),
[ADR-0009](adr/0009-engine-emits-facts-wire-is-a-projection.md)); because the WAL
carries the command timestamp, the republished bytes equal what the crashed run would
have sent. On (re)assignment the consumer seeks to
`lastSourceOffset() + 1`, so commands that were WAL-synced but whose offset commit was
lost in a crash are not re-consumed; the engine additionally drops any command whose
offset is `<= watermark` (idempotent apply), covering re-delivery inside one process
lifetime.

The crash window that used to lose events — after WAL `sync()`, before
`producer.flush()` — is therefore closed on the next start. This rests on each feed
topic being an ordered prefix of its event stream: constant key on `market.events`,
`partitions: 1` on both topics, idempotent producer, single publishing thread. Splitting
either topic into several partitions breaks the watermark read and needs a new ADR. The
topic being complete does not make it the authority on money: the ledger is
([ADR-0001](adr/0001-ledger-in-hot-path.md)).

## Observability

Prometheus scrapes `matching:9400` every 15s (`devops/prometheus.yml`); Grafana renders
an orders/s dashboard, fully file-provisioned under `devops/grafana/` with a **fixed
datasource `uid: prometheus`** — the fixed uid is what makes the dashboard portable;
without it the panel binds to a random per-install datasource uid and breaks on
clone/reset.

Note: `exchange_commands_processed_total` counts commands *ingested* from Kafka, not
applied — a duplicate dropped by the watermark check still increments it.
