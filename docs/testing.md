# Testing

`./gradlew test` runs every test, and CI runs the same suite through the build. The
Testcontainers layers need a running Docker daemon.

## Layers

| Layer               | Module                  | Tools                                        | Speed        |
|---------------------|-------------------------|----------------------------------------------|--------------|
| pure unit           | `:contracts`, `:engine` | JUnit 5, jqwik for the property test         | milliseconds |
| engine service      | `:engine`               | JUnit 5, hand-written doubles                | milliseconds |
| adapter             | `:matching-service`     | JUnit 5, a temporary directory               | milliseconds |
| service integration | `:matching-service`     | Testcontainers Kafka                         | 10 s and up  |
| gateway slice       | `:app`                  | Spring Boot test, Testcontainers TimescaleDB | seconds      |
| end-to-end          | `:e2e`                  | Testcontainers Kafka and TimescaleDB         | 30 s and up  |
| frontend            | `:frontend`             | vitest, jsdom                                | milliseconds |

There is no mocking framework below the gateway. Mockito appears only at the Spring
boundary, and the frontend mocks modules with vitest.

### Pure unit

Codec tests assert round-trips plus a loud failure on an unknown type byte. Layout tests
pin every type to fixed bytes, with one fixture per value of each one-byte field. Each
field holds a distinct byte pattern, so a swapped or shifted field fails. The book and the
ledger have no clock and no sequence numbers, so their tests assert whole fact lists by
equality. Order ids count accepted orders from zero, so the expected list is exact.

The ledger tests cover the deposit boundaries and the reservation mechanics in isolation.
A zero, negative or overflowing deposit is refused and leaves the balance untouched. A
failed reservation changes nothing, and a self-trade nets back to the start. A reservation
moves funds from available to reserved, and settlement takes the paying legs from reserved
and touches both legs of both parties. A release or settlement without a wallet throws,
and so does one that drives an amount below zero. Each touched balance is reported once,
in first-touch order.

The engine tests hold the exchange's scenarios and drive the pure core directly, with no
thread and no WAL. Each test applies records with explicit client order ids.
It asserts the command's whole fact list, balance changes included. Balances are never
read from the ledger: a balance assertion is the published balance change. Every balance
check therefore also checks what the engine publishes.

One property test drives the same core with random sequences of deposits, limit and
market orders and cancels. It builds a model from the published facts alone and checks
four things after every command. Per asset, available plus reserved over all users equals
the accepted deposits. No balance is negative. Each user's reserved funds equal what that
user's resting orders hold. No match has the same user on both sides, whatever
self-trade prevention mode the orders carry. A failing sequence is shrunk to a minimal one.

The book, ledger and engine tests group their tests in nested classes named after the
command under test. The engine's groups follow the path a command takes through the
engine. The class carries the noun and the method the predicate, so the report reads as a
sentence. Grouping is naming only. Nested classes are one level deep and hold tests and
nothing else, and no group has shared setup. Every test seeds and places its own orders.

```bash
./gradlew :engine:test --tests "*EngineTest\$Cancels"
```

### Engine service

The order service tests cover only what the shell adds: batching, the offset watermark
and recovery. One test records the order of calls and pins the rule the WAL stands on: a
batch is appended whole and synced once before its first fact is emitted. They run the real writer thread against a recording WAL and a
recording output. Futures carry no result, so every assertion reads the emitted facts,
the channel production uses. Sequence numbers, feed watermarks and the fact-to-event
mapping belong to the matching service
([ADR-0009](adr/0009-engine-emits-facts-wire-is-a-projection.md)). Its translator test is a
plain unit test.

Internal state is never inspected. A test submits a probe order that would cross the state
in question and asserts on the resulting facts. After a cancel, a crossing order that rests
proves the resting order is gone. After recovery, a crossing buy with the next order id
that matches both replayed asks proves the id counter and the book were rebuilt.

A recovery test builds state in one order service, closes it and opens a second on the
same log. Recovery emits every replayed fact, so the test drains them before probing.
Replay uses the same engine as live processing, so no feature gets its own replay test.
Identical replay is asserted once: write with a ticking clock, recover with a constant one
and compare the timestamps. Determinism is asserted by recovering two services from copies
of one log.

Checkpoint tests hold the shell to these promises, one test each, against an in-memory
snapshot store.

| Promise                                                           | How it is asserted                                                               |
|-------------------------------------------------------------------|----------------------------------------------------------------------------------|
| recovery loads the latest snapshot and replays only the tail      | only the tail replays, a probe crosses the book, the next snapshot covers it all |
| a failed checkpoint fails its request and matching continues      | a store that fails its save                                                      |
| a snapshot that does not match the journal stops startup          | a flipped bit, then an intact snapshot on an empty journal                       |
| one request at a time, and every request completes                | a store that blocks its save, closed mid-checkpoint                              |
| a checkpoint discards the journal before the snapshot's position  | the log records one call, with the position decoded from the stored snapshot     |
| a failed discard still completes the checkpoint                   | a log that fails its discard, then a probe                                       |
| a failed snapshot discards nothing                                | a store that fails its save, the log records no call                             |
| a checkpoint is taken every N records                             | seven records at N = 3 leave two snapshots, the last at position 6               |
| records replayed at startup count toward the next checkpoint      | a restart with a tail longer than N takes a checkpoint with no new command       |
| a failed automatic checkpoint is retried after N more records     | a store that fails its save, attempts counted record by record                   |
| a requested checkpoint restarts the count                         | a request between records leaves one snapshot where the count alone gives none   |
| a request returns the position and the size                       | the result against the journal length and the stored bytes                       |

The writer takes an automatic checkpoint after it completes the batch's futures. A test
therefore reads the store only after the next joined command or after closing the service.

One nested group bypasses the queue and processes hand-built batches. It covers mixed
batches that one-command-at-a-time submission never produces. A test waits by joining the
future, which completes after the WAL append and the match, so no sleeps are needed.

The ledger gates every place, so a test deposits generous funds first, at the lowest
source offsets. Orders follow at higher offsets. The order service exposes no ledger: a
balance assertion is the balance change in the command's facts.

### Adapter

The WAL test writes a real journal into a temporary directory and then damages it on
purpose. A flipped payload byte breaks the checksum, and a truncation tears the last frame.
The assertions pin the replay contract: stop at the first corrupt or incomplete frame, keep
everything before it and cut the file there. A record appended after a damaged tail must
survive the next replay. A zero-filled tail and a length past the end of the file count as
damage. The segmented log test forces rotation with a three-frame segment limit. It holds
the same contract for the last segment and expects a damaged earlier segment to stop
replay with the file untouched. It also pins the segment names to the position of their
first record, a replay that starts inside a segment or on a boundary without reading the
segments before it, and a missing segment stopping replay. Every sync mode must write a
journal that replays in full; the test cannot see whether a sync reached the disk. Discarding is pinned by the
file names left behind: a position inside a segment and one on a boundary both keep that
segment, and the last segment survives any position. A layout test pins the frame to fixed
bytes, with the standard CRC-32 check value as one fixture.

One test runs the order service on the file journal and the file snapshot store, with no
broker. It takes a checkpoint between two groups of commands, restarts on the directory
the checkpoint trimmed and takes a second snapshot. That snapshot must equal, byte for
byte, the one from a run that took the same commands with no checkpoint in between.

The HTTP server test starts the server on a free port with plain functions behind it and
calls it with a real client: the metrics text, the checkpoint result as one line, a failed
checkpoint as a server error and a refused method.

### Service integration

The matching-service tests run a real broker and a real matching service with a real
journal. Crashes and the recovery from them have their own class. Its first crash is a
lost offset commit. The test resets the consumer group to zero behind the service's back
and restarts it on the same journal. Reading the whole market feed then shows no
duplicate trades: the WAL watermark at system level.

Its second crash is the one [ADR-0006](adr/0006-recovery-republishes-unpublished-events.md)
closes: the WAL synced and the producer never flushed. The test opens an order service on
the same journal with sinks that only record, and submits commands at the offsets they
occupy. A real service restarted on that journal must then publish exactly the recorded
events. They must match byte for byte, follow what the first run published and repeat
nothing. A third test takes a checkpoint in that order service before the lost commands.
The restarted service then starts from the snapshot and publishes the same feeds.
A fourth test puts back an older copy of the journal after a run published its events, as
a sync that lied would leave it. The restarted service takes the lost command from Kafka
again and publishes its events a second time under the same sequence numbers.
A fifth test makes the broker refuse a market event for good. The service must stop with
the offset uncommitted, and a restart must publish the event without a gap in the feed.
A sixth test lets the broker refuse a trade and accept the smaller event after it. The
smaller event must not reach the feed before the trade does.

Two tests cover the checkpoint triggers end to end. A service with an interval of two
records leaves a snapshot after four commands, and a POST to its HTTP port leaves one at
the end of the journal.

Trade tests seed deposits first. An NSF case asserts the rejection lands on the account
stream under the user's key, and no trade is published. A crossing pair asserts each
party's own fill, maker first, followed by the balance changes. The test waits by polling
for observable progress against a deadline, never by sleeping.

### Gateway slice

Gateway tests boot the full Spring context on a random port, with TimescaleDB from
Testcontainers and Kafka absent. A mocked command publisher replaces the producer, and
tests verify the exact command published. Each test cleans the database first, in
foreign-key order.

| Test                        | Pins                                                                         |
|-----------------------------|------------------------------------------------------------------------------|
| `CommandControllerTest`     | order and deposit endpoints: happy path, invalid body, 401 without token     |
| `CredentialsControllerTest` | registration and login                                                       |
| `SessionControllerTest`     | refresh and logout, including refresh-token reuse after logout               |
| `ProblemDetailShapeTest`    | the problem-detail shape for each error status and the JWT filter            |
| `CandleControllerTest`      | the trades tape and the candle endpoint                                      |
| `AccountControllerTest`     | the account projection and the account endpoints                             |
| `OrderBookControllerTest`   | the order book projection and the book endpoint                              |

Auth tests drive the real filter chain, through a protected endpoint that exists in the
test sources only. Tokens for any user id are minted directly. The candle test records
hand-built trades at chosen timestamps, without Kafka. It forces an aggregate refresh, so
the assertion does not depend on the refresh policy's timing. It pins the candle
arithmetic, bucket alignment, the range filter, idempotence under redelivery and the 400
for an inverted range.

The account test projects hand-built account events, without Kafka, and reads the result
through the endpoints. It pins each order status, idempotence under a redelivered batch,
both client id filters and the JSON key sets. It also pins that one user cannot read
another's account.

The book test applies hand-built market events, without Kafka, and reads the book through
the endpoint. The book lives in memory, so each test starts from an emptied one. It pins
aggregation per level, the order of levels on both sides and the JSON key sets. A
redelivered batch applies only its new events. An event the book rejects leaves the
response unchanged, and the next valid event still applies. One test runs a writer against
concurrent readers and asserts that every snapshot is the state after a whole event. Two
tests hand the book's consumer an encoded batch and listen on the book stream. A batch
ends in one frame equal to the endpoint's response, and a rejected batch still pushes the
book it reached.

Kotlin test names are backtick sentences describing behaviour; Java tests use camelCase.

### End-to-end

The end-to-end test boots the gateway with real Kafka and TimescaleDB and runs the
matching service in-process. No image of the repo's own services is involved. The
test funds the user through the deposit endpoint. One partition keeps the deposits ahead
of the orders.

The flow registers over HTTP, seeds funds and opens the market-data WebSocket. It then
posts crossing orders and asserts the added-order and trade frames with their exact key
sets. That pins the public JSON and checks that no user id leaks. It polls the candle
endpoint until the trade's bucket appears. This is the one place real-time aggregation runs
end to end. Last, it polls the account endpoints until both orders are filled, each with
its own fill.

The cancel flow asserts the cancelled order, the open order and the reserved balance on
the account endpoints. It also listens on the book stream and pins the key sets of the
book frame and of a level. A third test makes the tape fail one poll twelve times and asserts
the trade still reaches the candles, which pins the unlimited retry.

Every test starts the engine on an empty journal against the same topics, so sequence
numbers restart. Deleting the users before each test clears the account projection with
them, and the order book is emptied beside it. Each test ends by polling the book endpoint
until it shows the book the engine's events leave. The book has then consumed the whole
test, so no late event reaches the emptied book of the next one.

The test waits for listener assignment before the first order, and reads frames with a
bounded poll. A cancelled order must not trade, which a short bounded poll asserts by
receiving nothing.

### Frontend

The build runs the UI checks too: unit tests, both linters, the format check and the
type check. A red vitest or a format violation fails CI like a Kotlin one.

The chart library needs a real canvas and throws under jsdom. Logic worth asserting
therefore lives in plain TypeScript modules, and components keep only wiring. A test file
sits next to the file it tests and ends in `.test.ts`; rename any scaffolded spec file.

| Test file      | Pins                                                                                       |
|----------------|--------------------------------------------------------------------------------------------|
| `candles`      | millisecond to second floors, a null bucket dropped, the monotonic guard after a reconnect |
| `apiError`     | problem-detail decoding, first message per field, no response as a network error           |
| `validation`   | the form schemas against the gateway's rules                                               |
| `AuthLogin`    | the four submit outcomes: blocked locally, success, form error, field errors               |
| `AuthRegister` | the register schema is wired and the submit registers                                      |
| `store`        | raw tokens in local storage, survival across a reload, logout, one shared refresh          |
| `http`         | one refresh and one retry on 401, none for auth endpoints, a failed refresh logs out       |
| `AppNavbar`    | the links shown signed out and signed in                                                   |
| `UserMenu`     | the menu's label and sign-out                                                              |

The monotonic guard keeps the chart from throwing on an out-of-order frame. Its watermark
must not advance on a rejected bucket. Component tests mount the real component with the
store and router mocked. Tokens must stay raw strings, because the request interceptor
reads storage without the store. A failed refresh clears tokens through the store, or the
store's signed-in state goes stale.

## Where a new test goes

| Change                                                      | Test                                               |
|-------------------------------------------------------------|----------------------------------------------------|
| a byte layout                                               | the codec test and the layout test's fixed bytes   |
| matching semantics                                          | `OrderBookTest`, exact fact lists                  |
| fact-to-event mapping, sequence numbers, the watermark cut  | `FeedTranslatorTest`                               |
| one command's exchange semantics                            | `EngineTest`                                       |
| an invariant of the ledger over any command sequence        | `EngineConservationTest`                           |
| single-writer semantics: WAL order, batching, ids, recovery | `OrderServiceTest`, with probes                    |
| checkpoints and recovery from a snapshot                    | `OrderServiceCheckpointTest`, with probes          |
| a WAL, snapshot store or sink implementation                | an adapter test beside it, real I/O                |
| the journal and the snapshot store working together         | `CheckpointOnFilesTest`, real files, no broker     |
| the Kafka loop: offsets, commits, redelivery                | `MatchingRunnerIntegrationTest`                    |
| a crash of the matching service and its recovery            | `MatchingRunnerCrashRecoveryTest`                  |
| the HTTP contract, auth, validation                         | a gateway slice test with the mocked publisher     |
| a projection in the gateway                                 | a gateway slice test with hand-built events        |
| a user-visible flow across gateway, engine and Kafka        | `:e2e`, only when the lower layers cannot cover it |
| frontend logic                                              | vitest beside a plain TypeScript module            |

## Known gaps

- The writer's fail-stop path is untested.
- The book has no property test for a book that never crosses.
- The candle rows have no pinning test. The slice test reads them back into the gateway's
  own class, so a rename passes while the chart breaks. Neither the rows nor the frames are
  tied to the UI's hand-written types.
- The UI's bar rule and the database's bucket rule are tested apart. Nothing replays one
  trade list through both and compares.
- Nothing exercises the WebSocket lifecycle or the chart wiring. That needs a fake
  WebSocket or a browser-mode runner.
