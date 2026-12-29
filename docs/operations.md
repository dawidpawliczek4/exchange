# Operations

The `justfile` is the entry point for everything operational, and a bare `just` lists
every recipe. The Gradle and Compose commands below are what the recipes expand to.

## Local development

Start Kafka and the database in containers, then run each service from Gradle.

```bash
docker compose -f devops/docker-compose.yml up -d kafka postgres
./gradlew :matching-service:run
./gradlew :app:bootRun
./gradlew :agent-crowd:run
cd frontend && pnpm dev
```

| Service          | Needs                                            | Listens on | State                                 |
|------------------|--------------------------------------------------|------------|---------------------------------------|
| matching service | Kafka                                            | 9400       | WAL and snapshot in `DATA_DIR`        |
| gateway          | Kafka, TimescaleDB                               | 8080, 8081 | the database                          |
| bot crowd        | Kafka, a matching service, the migrated database | 9401       | bot user rows; runs until interrupted |
| frontend         | the gateway and a source of trades               | 5173       | none                                  |

The database is TimescaleDB everywhere: Compose, Kubernetes and both Testcontainers
setups. It must be the Community build, because continuous aggregates need its license.
A plain Postgres image fails at gateway boot, since the schema migration creates the
extension.

The UI reaches the gateway through the dev server's proxy and needs trades from the crowd
or from `just demo`. When the gateway runs elsewhere, set its WebSocket host in the frontend's
local env file. The Gradle dev task starts the same Vite server through Gradle's own Node,
for machines without pnpm. The Gradle frontend build produces a static bundle for CI and
images.

The gateway serves its OpenAPI description and a Swagger UI at `/swagger-ui.html`. The EKS
and homelab overlays turn both off.

```bash
./gradlew build
./gradlew spotlessApply
```

The first command is what CI runs: compile, test and the format check. Run the second
before committing.

## Configuration

| Variable                                | Service                 | Default                                     |
|-----------------------------------------|-------------------------|---------------------------------------------|
| `KAFKA_BOOTSTRAP_SERVERS`               | matching service, crowd | `localhost:9092`                            |
| `DATA_DIR`                              | matching service        | the working directory                       |
| `CHECKPOINT_EVERY_RECORDS`              | matching service        | 1000000, and 0 turns the count off          |
| `WAL_SYNC`                              | matching service        | `batch`; also `record` and `none`           |
| `SPRING_KAFKA_BOOTSTRAP_SERVERS`        | gateway                 | `localhost:9092`                            |
| `SPRING_DATASOURCE_URL`                 | gateway                 | `jdbc:postgresql://localhost:5432/exchange` |
| `POSTGRES_USER`                         | gateway                 | `exchange`                                  |
| `POSTGRES_PASSWORD`                     | gateway                 | `exchange`                                  |
| `EXCHANGE_PROJECTION_RETRY_INTERVAL_MS` | gateway                 | 1000                                        |
| `EXCHANGE_API_DOCS_ENABLED`             | gateway                 | true                                        |
| `JWT_SECRET`                            | gateway                 | a development key                           |
| `JWT_ACCESS_TTL_SECONDS`                | gateway                 | 3600                                        |
| `JWT_REFRESH_TTL_SECONDS`               | gateway                 | 2592000                                     |
| `BOT_COUNT`                             | crowd                   | 100                                         |
| `MID_PRICE`                             | crowd                   | 10000                                       |
| `PRICE_BAND`                            | crowd                   | 100                                         |
| `SEED`                                  | crowd                   | 42                                          |
| `DATABASE_URL`                          | crowd                   | `jdbc:postgresql://localhost:5432/exchange` |
| `DATABASE_USERNAME`                     | crowd                   | `exchange`                                  |
| `DATABASE_PASSWORD`                     | crowd                   | `exchange`                                  |
| `VITE_WS_URL`                           | frontend                | the page's own origin, under `/api`         |

## Build system

Gradle multi-module with a version catalog and precompiled convention plugins.

| Plugin                                    | Applies                                                 | Used by                                     |
|-------------------------------------------|---------------------------------------------------------|---------------------------------------------|
| `buildsrc.convention.kotlin-jvm`          | Kotlin toolchain 25, JUnit Platform                     | `:matching-service`, `:agent-crowd`, `:e2e` |
| `buildsrc.convention.spring-boot-service` | Kotlin toolchain 25, Spring Boot, Kotlin Spring and JPA | `:app`                                      |
| `buildsrc.convention.spotless`            | Palantir Java Format for Java, ktlint for Kotlin        | every JVM module                            |

The Java libraries apply the plain Java library plugin plus the format plugin. Spring
starters in the catalog carry no version, because the Spring Boot BOM controls them. A
precompiled plugin cannot use the generated catalog accessor, so the Spring plugin reads
the catalog through the extension API.

## Docker Compose

```bash
just compose-up
just demo
just compose-down
just compose-reset
```

The first brings up the whole stack and the crowd starts trading at once. The demo
registers a user and posts two crossing orders; it needs jq. The third stops the stack
and keeps the volumes. The last stops it and wipes every volume.

| Service      | Image                   | Host port | Volume        | Restarts   |
|--------------|-------------------------|-----------|---------------|------------|
| `kafka`      | `apache/kafka`, KRaft   | 9092      | `kafkadata`   |            |
| `matching`   | built from the repo     | 9400      | `journal`     | on failure |
| `gateway`    | built from the repo     | 8080      |               |            |
| `crowd`      | built from the repo     |           |               | on failure |
| `postgres`   | `timescale/timescaledb` | 5432      | `pgdata`      |            |
| `prometheus` | `prom/prometheus`       | 9090      | `promdata`    |            |
| `grafana`    | `grafana/grafana`       | 3000      | `grafanadata` |            |

The gateway waits for the Kafka and database health checks. The crowd retries its account
seed until the gateway's migration has run. Inside the network, Kafka is at `kafka:29092`. The database name, user and password are all `exchange`. Grafana
admits anonymous viewers.

The crowd's variables pass through from the shell, so `BOT_COUNT=1000 just compose-up`
reconfigures it. The demo's orders trade against bot bids, because the bots quote around
the mid price. The crowd is not in the Kubernetes manifests yet.

`just checkpoint` asks the matching service for a checkpoint on port 9400 and prints the
journal position, the snapshot size and the time it took. The service also takes one by
itself every `CHECKPOINT_EVERY_RECORDS` journal records.

The journal volume holds the journal and the snapshot, so the book survives container
restarts. An incompatible WAL format
change therefore needs a reset. So does any change to the schema migration or the
database image. There is one migration and no deployment to migrate, so a schema change
edits it and starts from an empty volume.

## Kubernetes

The manifests are a Kustomize base with one overlay per cluster. The base holds three
namespaces and a Strimzi-managed Kafka with its topics. It also holds the database, the
matching service with its journal volume, the gateway and the frontend behind nginx.

| Overlay   | Images from                 | Traffic enters through           | Secrets                                                    |
|-----------|-----------------------------|----------------------------------|------------------------------------------------------------|
| `kind`    | the local Docker build      | a port forward                   | development defaults                                       |
| `eks`     | GitHub's container registry | Cloudflare and an AWS balancer   | JWT key, database login and DNS token from Secrets Manager |
| `homelab` | GitHub's container registry | a Cloudflare Tunnel, LAN and VPN | JWT key, database login and tunnel token from a local file |

Every overlay pulls the Strimzi operator at a pinned version. The deploy, monitoring and
status recipes take the environment's name and default to `kind`. Each picks the matching
`kubectl` context itself, whichever one is active. Prometheus and Grafana stay outside
Kustomize: the monitoring recipe generates the dashboard config map from the same dashboard
files Compose uses.

Every push to `main` that passes the tests publishes the gateway, matching, crowd and
frontend images to GitHub's container registry. The tag is the full commit hash.

### Local cluster with kind

```bash
just up
just status
kubectl port-forward svc/frontend -n exchange 8080:80
just down
```

The first command builds everything from an empty kind cluster to monitoring. With the
port forwarded, the UI is at the root and the gateway under `/api`. `just down` deletes the
cluster.

### Homelab with k3s

The homelab runs the public instance at <https://exchange.pawliczek.dev> on a single k3s
node.

```
browser → Cloudflare → tunnel → cloudflared → nginx → frontend files
                                                    → /api → gateway
```

Cloudflare terminates TLS. The tunnel is an outbound connection from the cluster, so the
router and the host firewall open no port to the internet. Behind it nginx serves the
frontend and forwards the API and the WebSocket to the gateway over plain HTTP.

The cluster needs three things before the first deploy:

1. k3s with its bundled Traefik disabled, because nginx takes port 80 on the node.
2. A `secrets.env` in the homelab overlay, copied from the example file beside it. Git
   ignores it.
3. A tunnel in the Cloudflare dashboard, with a route from the public hostname to
   `http://frontend.exchange.svc.cluster.local:80`.

```bash
just deploy homelab
just monitoring homelab
```

The homelab and EKS overlays share one set of image tags. To release a new version, set
them to a published commit hash and deploy again. Deploying a changed secret restarts the
pods that read it.

The database takes its user and password from the secret only when its volume is empty. To
change the password later, change it in the database first, then in `secrets.env`, and
deploy. The gateway opens no new database connections in between.

nginx limits requests per client address and answers 429 above the limit.

| Requests           | Sustained rate | Burst |
|--------------------|----------------|-------|
| login and register | 10 per minute  | 10    |
| deposits           | 10 per minute  | 5     |
| place and cancel   | 20 per second  | 40    |

The client address comes from a header Cloudflare sets, so requests from the LAN or the
VPN are not limited.

### AWS with EKS

The EKS environment runs the same manifests and images as the homelab and starts with empty
state. It lives only for a session, at <https://exchange-aws.pawliczek.dev>.

```
browser → Cloudflare → load balancer → nginx → frontend files
                                             → /api → gateway
```

TLS ends at Cloudflare and again at the load balancer. Behind the balancer traffic is plain
HTTP inside the VPC. The balancer accepts connections from Cloudflare's addresses only,
because nginx trusts the client address Cloudflare sends. A controller in the cluster keeps
the DNS record pointed at the current balancer.

The account needs four things before the first deploy:

1. The shared Terraform stack applied, and the validation record it prints added to the
   Cloudflare zone.
2. The zone's TLS mode set to Full (strict).
3. A Cloudflare API token with Zone Read and DNS Edit on that zone.
4. The values below stored as one JSON object in the AWS secret `exchange/eks`. The shared
   stack creates that secret empty.

| Field               | Value                                               |
|---------------------|-----------------------------------------------------|
| `JWT_SECRET`        | a random key, different from the homelab's          |
| `POSTGRES_USER`     | the user the database is created with               |
| `POSTGRES_PASSWORD` | a random password                                   |
| `CF_API_TOKEN`      | the Cloudflare token                                |
| `CF_ZONE_ID`        | the zone's identifier from the Cloudflare dashboard |

```bash
just aws-up
just aws-down
```

The first creates the cluster and deploys everything to it. The second deletes the load
balancer, the DNS record and the volumes before the cluster. Controllers create those three
outside Terraform, so destroying the cluster alone leaves them behind and billed.

An operator in the cluster copies the AWS secret into the Kubernetes secret the pods read
([ADR-0018](adr/0018-eks-secrets-come-from-secrets-manager.md)). It refreshes the copy every
hour and does not restart the pods. Restart them after a change. The AWS secret survives
`just aws-down`.

## Resetting state

| What                     | How                                                                |
|--------------------------|--------------------------------------------------------------------|
| everything under Compose | `just compose-reset`                                               |
| the WAL in local dev     | delete `journal` and `snapshots`, then `just compose-reset`        |
| the kind cluster         | `just down`                                                        |
| the EKS environment      | `just aws-down`                                                    |

Sequence numbers restart with an empty journal, while the topics and the account
projection still hold the old ones. Reset the journal, the topics and the database
together.

An access token from before a reset stays valid until it expires. A command sent with it
can name a user the new database lacks, which stalls the account projection. Log in again
after a reset.
