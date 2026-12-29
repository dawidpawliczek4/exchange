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

# Apply an environment's overlay (kind, homelab or eks) to that environment's cluster
deploy env="kind":
    #!/usr/bin/env bash
    set -euo pipefail
    k="kubectl --context $(just cluster={{cluster}} _context {{env}})"
    $k apply -f devops/k8s/base/namespaces.yaml
    $k apply -k devops/k8s/strimzi
    $k wait --for=condition=Established crd -l app=strimzi --timeout=60s
    $k apply -k devops/k8s/overlays/{{env}}
    $k wait --for=condition=Available deploy/strimzi-cluster-operator -n kafka --timeout=300s
    $k wait kafka/exchange-kafka -n kafka --for=condition=Ready --timeout=600s
    $k wait kafkatopic --all -n kafka --for=condition=Ready --timeout=120s
    $k rollout status statefulset/postgres -n exchange --timeout=300s
    $k rollout status deploy/gateway -n exchange --timeout=300s
    $k rollout status statefulset/matching -n exchange --timeout=300s
    $k rollout status deploy/frontend -n exchange --timeout=300s
    if [ "{{env}}" = eks ]; then
      $k wait ingress/exchange -n exchange --for=jsonpath='{.status.loadBalancer.ingress[0].hostname}' --timeout=300s
    fi

# Deploy Prometheus + Grafana (dashboard ConfigMap generated from devops/grafana/dashboards/)
monitoring env="kind":
    #!/usr/bin/env bash
    set -euo pipefail
    k="kubectl --context $(just cluster={{cluster}} _context {{env}})"
    $k apply -f devops/k8s/base/namespaces.yaml
    $k create configmap grafana-dashboards -n monitoring \
      --from-file=devops/grafana/dashboards/ \
      --dry-run=client -o yaml | $k apply -f -
    $k apply -f devops/k8s/prometheus.yaml -f devops/k8s/grafana.yaml
    $k rollout status deploy/prometheus deploy/grafana -n monitoring --timeout=180s

# Show cluster state (Kafka layer + apps)
status env="kind":
    #!/usr/bin/env bash
    set -euo pipefail
    k="kubectl --context $(just cluster={{cluster}} _context {{env}})"
    $k get kafka,kafkanodepool,kafkatopic,pods -n kafka
    $k get pods,statefulset,deploy -n exchange
    $k get pods,deploy -n monitoring

[private]
_context env:
    #!/usr/bin/env bash
    set -euo pipefail
    case "{{env}}" in
      kind) echo "kind-{{cluster}}" ;;
      homelab | eks) echo "{{env}}" ;;
      *) echo "unknown environment: {{env}} (kind, homelab or eks)" >&2; exit 1 ;;
    esac

# Delete the kind cluster (everything goes)
down:
    kind delete cluster --name {{cluster}}

# --- AWS (EKS) ---------------------------------------------------------------

# Create the EKS cluster and deploy everything to it; Terraform asks before applying
aws-up:
    terraform -chdir=devops/aws/cluster init -input=false
    terraform -chdir=devops/aws/cluster apply
    aws eks update-kubeconfig --region eu-central-1 --name exchange --alias eks
    just deploy eks
    just monitoring eks

# Remove what the cluster created outside Terraform, then the cluster; Terraform asks before destroying
aws-down: aws-drain
    terraform -chdir=devops/aws/cluster destroy

# Delete the load balancer, the DNS record and the volumes of the EKS environment
aws-drain:
    just _drain eks

[private]
_drain env:
    #!/usr/bin/env bash
    set -euo pipefail
    if [ "{{env}}" = homelab ]; then
      echo "refusing to delete the homelab's data" >&2
      exit 1
    fi
    k="kubectl --context $(just cluster={{cluster}} _context {{env}})"
    until_empty() {
      for _ in $(seq 60); do
        out=$("${@:2}")
        [ -z "$out" ] && return 0
        sleep 5
      done
      echo "still present after 5 minutes: $1" >&2
      return 1
    }
    host=$($k get ingress exchange -n exchange --ignore-not-found -o jsonpath='{.spec.rules[0].host}')
    $k delete ingress exchange -n exchange --ignore-not-found --timeout=300s
    if [ -n "$host" ]; then
      ns=$(dig +short NS "${host#*.}" | head -1)
      until_empty "DNS record $host" dig +short "$host" "@$ns"
    fi
    if $k get crd kafkas.kafka.strimzi.io >/dev/null 2>&1; then
      $k delete kafkatopic --all -n kafka --timeout=120s
      $k delete kafka,kafkanodepool --all -n kafka --timeout=300s
    fi
    for ns in exchange kafka monitoring; do
      $k delete statefulset,deployment --all -n "$ns" --timeout=300s
      $k delete pvc --all -n "$ns" --timeout=300s
    done
    until_empty "persistent volumes" $k get pv -o name
    if $k get crd externalsecrets.external-secrets.io >/dev/null 2>&1; then
      $k delete externalsecret --all -n exchange --timeout=120s
    fi
