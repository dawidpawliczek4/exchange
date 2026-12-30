# CLAUDE.md

A trading-exchange matching engine growing into a market-simulation platform. It is
Dawid's engineering thesis (defense February 2027). Scope lives in `docs/thesis-plan.md`;
read it before proposing new scope.

Gradle multi-module on JDK 25: a framework-free Java engine, Kotlin/Spring Boot services,
a Vue frontend. This file holds commands, the module map, conventions and pointers. The
facts about the system live in `docs/`. Before writing a doc page, a code comment or a
commit message, read `docs/STYLE_GUIDE.md` and follow it: system level, no code in
prose, no filler words, edit the paragraph rather than append to it.

## Docs

| Page                   | Read it for                                                |
|------------------------|------------------------------------------------------------|
| `docs/architecture.md` | modules, order path, wire formats, single writer, recovery |
| `docs/operations.md`   | running locally, Compose, kind, build system, resets       |
| `docs/testing.md`      | test layers and conventions; match them when writing tests |
| `docs/benchmarking.md` | results, methodology, what not to overwrite                |
| `docs/adr/`            | why the load-bearing decisions were made                   |
| `docs/thesis-plan.md`  | scope, schedule, cut order, what is deliberately out       |
| `docs/STYLE_GUIDE.md`  | how to write anything here: docs, code comments, commits   |

## Commands

The `justfile` is the operational entry point; `just` lists every recipe. Gradle directly:

```bash
./gradlew build                                    # compile + test + spotlessCheck, what CI runs
./gradlew test                                     # all module tests
./gradlew :engine:test --tests "*OrderBookTest"    # one test class
./gradlew spotlessApply                            # format before committing; build fails on violations

docker compose -f devops/docker-compose.yml up -d kafka postgres
./gradlew :matching-service:run                    # needs Kafka
./gradlew :app:bootRun                             # needs Kafka and Postgres
./gradlew :agent-crowd:run                         # needs Kafka and migrated Postgres; BOT_COUNT MID_PRICE PRICE_BAND SEED
./gradlew :frontend:build                          # vue-tsc + vite build into frontend/build/dist
cd frontend && pnpm dev                            # UI with HMR, or ./gradlew :frontend:pnpmDev

just compose-up / just demo / just compose-reset   # full stack in Docker
```

Benchmarks: a bare `./gradlew :benchmark:jmh` completes only the order book and engine
harnesses; the order service ones need `wal.dir` and run from the jar. Read
`docs/benchmarking.md` first. `benchmark/results/` is a committed archive behind thesis
numbers; never delete or overwrite it.

## Module map

Orders flow gateway or crowd → `commands` → matching-service → `events.market` and
`events.account` → gateway → WebSocket, trades and account tables → frontend. The engine
never touches Kafka or Spring.

| Module              | What it is                                                                  |
|---------------------|-----------------------------------------------------------------------------|
| `:contracts`        | The wire: commands, market and account events, their fixed-width codecs     |
| `:engine`           | Order book, ledger and the pure `Engine` core inside a single-writer shell  |
| `:matching-service` | Hosts the engine off Kafka: WAL, fact-to-event translation, metrics         |
| `:app`              | Gateway: JWT auth, order REST, market-data WebSocket, candles, account view |
| `:agent-crowd`      | Zero-intelligence bots: seeded user rows, random limit orders through Kafka  |
| `:frontend`         | Vue trading UI: a candles chart fed by the WebSocket                        |
| `:benchmark`        | JMH throughput and HdrHistogram latency harnesses                           |
| `:e2e`              | Testcontainers Kafka + TimescaleDB, gateway and matching service in-process |