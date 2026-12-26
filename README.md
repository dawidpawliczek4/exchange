# exchange

A small trading-exchange matching engine, built as a learning project.

A live instance runs at [exchange.pawliczek.dev](https://exchange.pawliczek.dev).

I wanted to understand two things:

1. How an exchange actually works
2. How distributed systems work

---

### Modules

| Module              | Language             | Role                              |
|---------------------|----------------------|-----------------------------------|
| `:contracts`        | Java                 | The wire: shared types + codec.   |
| `:engine`           | Java                 | The core.                         |
| `:matching-service` | Kotlin               | Runs the engine off Kafka.        |
| `:app`              | Kotlin + Spring Boot | Gateway: REST in, trades out.     |
| `:agent-crowd`      | Kotlin               | Bot crowd trading via Kafka.      |
| `:frontend`         | Vue 3 + Vite         | Trading UI (pnpm via Gradle).     |
| `:benchmark`        | Java + JMH           | Measures the engine.              |
| `:e2e`              | Kotlin               | Full-stack test (Testcontainers). |

Orders flow `gateway → commands → matching-service → events.market → gateway`. The gateway
validates and publishes; the matching service consumes commands, matches them in the engine, and
publishes the trades back; the gateway fans those out over WebSocket.

Deeper documentation lives in [docs/](docs/README.md) — architecture, operations,
benchmarking, and the decision records ([ADRs](docs/adr/README.md)).

---

## Running it

Brings up Kafka, the matching service, the gateway, and the bot crowd — so the book is
live immediately (requires Docker):

```bash
docker compose -f devops/docker-compose.yml up -d --build
```

Then drive it — or run `just demo` for the whole flow in one command (needs `jq` and `websocat`):

```bash
# Watch trades over WebSocket
websocat ws://localhost:8080/marketdata/events/stream

# Register a user → { "accessToken": "...", "refreshToken": "..." }
TOKEN=$(curl -sX POST localhost:8080/auth/credentials/register \
  -H 'Content-Type: application/json' \
  -d '{"email":"trader@example.com","password":"password123"}' | jq -r .accessToken)

# Fund that user with both assets
for asset in QUOTE BASE; do
  curl -X POST localhost:8080/deposit -H "Authorization: Bearer $TOKEN" \
    -H 'Content-Type: application/json' -d "{\"asset\":\"$asset\",\"quantity\":1000000}"
done

# POST two crossing orders as that user (self-trade; register a second user for real maker/taker)
curl -X POST localhost:8080/order -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"side":"BUY","price":100,"market":false,"quantity":5}'
curl -X POST localhost:8080/order -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"side":"SELL","price":100,"market":false,"quantity":5}'
  
# → the trade shows up in the websocat

# Shut down
docker compose -f devops/docker-compose.yml down
```

### Tests & benchmarks

Requires JDK 25 (the Gradle toolchain fetches it if missing).

```bash
./gradlew test            # all module tests
./gradlew :benchmark:jmh  # JMH benchmarks — runs BOTH harnesses; see docs/benchmarking.md first
```

### Local development

To iterate on a service without rebuilding its image, bring up the containers it needs and run it
from Gradle (Kafka defaults to `localhost:9092`):

```bash
docker compose -f devops/docker-compose.yml up -d kafka postgres
./gradlew :matching-service:run   # needs Kafka
./gradlew :app:bootRun            # needs Kafka and Postgres
./gradlew :agent-crowd:run        # bot crowd; needs Kafka, a running matching service and the migrated database
```

## Kubernetes

The same stack also runs on Kubernetes: Strimzi-managed Kafka, the two services, Postgres, and the
monitoring pair. Manifests live in `devops/k8s/` as plain YAML applied by the justfile.

### Local (kind)

Requires `docker`, `kind`, `kubectl`, and `just`:

```bash
just up      # kind cluster → namespaces → Postgres → Strimzi → Kafka → build images → load → apps → monitoring
just status  # everything green?
just down    # delete the cluster
```

The gateway service is ClusterIP; to drive it, forward it to localhost and reuse the curl/websocat
block from [Running it](#running-it):

```bash
kubectl port-forward svc/gateway -n exchange 8080:80
```

### Homelab (k3s)

The live instance runs on a single k3s node behind a Cloudflare Tunnel. Setup and deployment are in
[docs/operations.md](docs/operations.md#homelab-with-k3s).

### Observability

The matching service exposes Micrometer/Prometheus metrics on `:9400/metrics` (order throughput, JVM,
Kafka). Both Compose and the Kubernetes stack add Prometheus (`localhost:9090` under Compose) and
Grafana (`localhost:3000`, no login) with an orders/s dashboard provisioned from `devops/` — nothing
to click. Post orders with `just demo` and watch the curve.

### Configuration

The matching service writes every command to a segmented write-ahead log and takes periodic
checkpoints. On restart it loads the last checkpoint and replays the log written after it. Under
Compose both live on the `journal` volume, so they survive container restarts.

Kafka bootstrap defaults to `localhost:9092`; Compose wires the services to the broker at
`kafka:29092`. Override per service:

- matching service — `KAFKA_BOOTSTRAP_SERVERS`
- gateway — `SPRING_KAFKA_BOOTSTRAP_SERVERS`

---
## Tech stack

Java 25 · Kotlin · Spring Boot 4 · Apache Kafka · TimescaleDB · Micrometer + Prometheus +
Grafana · Gradle (multi-module, version catalog, convention plugins) · JMH · JUnit 5.
