cluster := "exchange"

default:
    @just --list

# --- Gradle ------------------------------------------------------------------

# Build everything with Gradle
build:
    ./gradlew build

# Run tests/checks
test:
    ./gradlew check

# Clean build artifacts
clean:
    ./gradlew clean

# --- Docker Compose (local stack) --------------------------------------------

# Bring up the whole stack (Kafka + matching + gateway + bot crowd)
compose-up:
    docker compose -f devops/docker-compose.yml up -d --build

# Stop the stack
compose-down:
    docker compose -f devops/docker-compose.yml down

# Stop the stack and wipe all volumes (journal, pgdata, kafkadata) — fresh state on next up
compose-reset:
    docker compose -f devops/docker-compose.yml down -v

# Ask the matching service for a checkpoint and print its position, size and time
checkpoint:
    curl -fsS -X POST localhost:9400/checkpoint

# Register two demo users, fund them and cross their orders (needs jq; run `just compose-up` first)
demo:
    #!/usr/bin/env bash
    set -euo pipefail
    for side in BUY SELL; do
      token=$(curl -sX POST localhost:8080/auth/credentials/register \
        -H 'Content-Type: application/json' \
        -d "{\"email\":\"demo+$RANDOM$RANDOM@example.com\",\"password\":\"password123\"}" | jq -r .accessToken)
      curl -sX POST localhost:8080/deposit -H "Authorization: Bearer $token" \
        -H 'Content-Type: application/json' -d '{"asset":"QUOTE","quantity":1000000}'
      curl -sX POST localhost:8080/deposit -H "Authorization: Bearer $token" \
        -H 'Content-Type: application/json' -d '{"asset":"BASE","quantity":1000}'
      curl -sX POST localhost:8080/order -H "Authorization: Bearer $token" \
        -H 'Content-Type: application/json' \
        -d "{\"side\":\"$side\",\"price\":100,\"market\":false,\"quantity\":5}"
    done
    echo "posted two crossing orders — watch: websocat ws://localhost:8080/marketdata/events/stream"

# --- Kubernetes (kind + Strimzi) ---------------------------------------------

# Full bootstrap from scratch: kind + Strimzi + Kafka + gateway + matching + monitoring
up: cluster images load deploy monitoring

# Create the kind cluster
cluster:
    kind create cluster --name {{cluster}}

# Build the service images
images:
    docker build -f devops/app.Dockerfile -t exchange-gateway:dev .
    docker build -f devops/matching-service.Dockerfile -t exchange-matching:dev .
    docker build -f devops/frontend.Dockerfile -t exchange-frontend:dev .

# Load the service images into the kind cluster
load:
    kind load docker-image exchange-gateway:dev exchange-matching:dev exchange-frontend:dev --name {{cluster}}

# Apply an overlay (kind or eks): Strimzi, Kafka, Postgres, gateway, matching
deploy overlay="kind":
    kubectl apply -f devops/k8s/base/namespaces.yaml
    kubectl apply -k devops/k8s/strimzi
    kubectl wait --for=condition=Established crd -l app=strimzi --timeout=60s
    kubectl apply -k devops/k8s/overlays/{{overlay}}
    kubectl wait --for=condition=Available deploy/strimzi-cluster-operator -n kafka --timeout=300s
    kubectl wait kafka/exchange-kafka -n kafka --for=condition=Ready --timeout=600s
    kubectl wait kafkatopic --all -n kafka --for=condition=Ready --timeout=120s
    kubectl rollout status statefulset/postgres -n exchange --timeout=300s
    kubectl rollout status deploy/gateway -n exchange --timeout=300s
    kubectl rollout status statefulset/matching -n exchange --timeout=300s
    kubectl rollout status deploy/frontend -n exchange --timeout=300s
    {{ if overlay == "eks" { "kubectl wait ingress/exchange -n exchange --for=jsonpath='{.status.loadBalancer.ingress[0].hostname}' --timeout=300s" } else { "" } }}

# Deploy Prometheus + Grafana (dashboard ConfigMap generated from devops/grafana/dashboards/)
monitoring:
    kubectl apply -f devops/k8s/base/namespaces.yaml
    kubectl create configmap grafana-dashboards -n monitoring \
      --from-file=devops/grafana/dashboards/ \
      --dry-run=client -o yaml | kubectl apply -f -
    kubectl apply -f devops/k8s/prometheus.yaml -f devops/k8s/grafana.yaml
    kubectl rollout status deploy/prometheus deploy/grafana -n monitoring --timeout=180s

# Show cluster state (Kafka layer + apps)
status:
    kubectl get kafka,kafkanodepool,kafkatopic,pods -n kafka
    kubectl get pods,statefulset,deploy -n exchange
    kubectl get pods,deploy -n monitoring

# Delete the kind cluster (everything goes)
down:
    kind delete cluster --name {{cluster}}
