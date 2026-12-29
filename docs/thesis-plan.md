# Engineering thesis plan

Source of truth for scope. Check the scope (§2), the cut order (§3) and the further-work
list before proposing anything new. Translated from the Polish `plan_inzynierka.md` of
20 October 2026, which supersedes revision 3; the thesis itself is written in Polish.

As of 20 October 2026. Defense February 2027, submission mid-January 2027, budget
240–440 h.

## 1. Topic

Working title (PL): Platforma symulacji giełdy z deterministycznym rdzeniem
transakcyjnym — trwałość i odzysk po awarii oraz wdrożenie i eksploatacja w chmurze.

Working title (EN): An exchange-simulation platform with a deterministic transactional
core — durability and crash recovery, cloud deployment and operations.

A spot exchange: bots and users place orders, the engine matches them, the ledger
settles them, the frontend shows the book, the chart and the balances. The engine is
built like a database. Every command reaches the WAL before it executes, state replays
deterministically, checkpoints shorten recovery, and simulation tests show crash safety.
The whole system runs on AWS EKS with infrastructure as code, GitOps, autoscaling,
monitoring, alerts and a runbook, and is load-tested.

Two pillars of contribution:

| Pillar                    | Content                                                            |
|---------------------------|--------------------------------------------------------------------|
| durability and recovery   | WAL, checkpointing, deterministic simulation testing, measurements |
| deployment and operations | AWS EKS, Terraform, ArgoCD, observability, load test               |

The thesis type is "a program and/or an IT system": a working installation, a comparison
with other solutions, use cases, user and programmer documentation. The thesis language
is the advisor's call. Advisor: dr Wiktor Zychla.

## 2. Scope

### A. Closing the user loop

- [x] Event contract: `OrderAccepted`, `BalanceChanged` on `events.account`, `OrderAdded` on `events.market`, codecs and tests
- [x] Layout freeze: golden bytes for the command, event and WAL codecs
- [x] Deposit endpoint in the gateway. Deviation: an explicit deposit instead of funds at registration, no treasury
- [x] Cancel endpoint in the gateway
- [x] Account projection from `events.account`, served under `GET /account`: balances, orders with fills, deposits. Balances come from the ledger's events, never recomputed from trades
- [x] Book projection from `events.market`, served as `GET /marketdata/book` and pushed on the WebSocket
- [ ] Frontend: book, order form, balances, own orders with cancel, trade tape
- [x] `just demo`, the README quick start and the e2e test go through the gateway
- [x] `rust-core/` out of `main`
- [x] `submitOffer` wired with a rejection metric, or removed

### B. Durability and recovery

- [x] Checkpoint: snapshot of book, ledger, sequence and id counters and offset watermark, on demand and every N records, CRC-framed; replay is the last snapshot plus the journal tail
- [ ] Measurement: recovery time against journal length, with and without a checkpoint

### C. Correctness evidence

- [x] DST minimal: crash after sync before publish, crash after publish before offset commit, a torn last frame and a journal sync that never reached the disk are tested. A crash before sync and a restart mid-batch reduce to these cases
- [x] Golden bytes for the command, event and WAL codecs
- [ ] JSON pinning: the WebSocket frames (done in e2e) and `GET /marketdata/candles`

### D. Crowd

- [x] Zero-intelligence traders
- [ ] Market maker: fixed spread, inventory limit, cancels by its own client order ids; configurable mix and seed

### E. Cloud and operations on AWS

Details are decided when this work starts.

- [ ] Terraform: VPC, EKS, node group, IAM with Pod Identity; `just aws-up` and `just aws-down` create and destroy the environment, which lives only during a session
- [ ] On the cluster: Strimzi Kafka, matching service, gateway, TimescaleDB, crowd, Prometheus and Grafana
- [ ] Ingress with TLS; JWT and database secrets from Secrets Manager through External Secrets and Pod Identity
- [ ] GitOps: ArgoCD syncs the manifests for AWS
- [ ] Autoscaling: HPA on the gateway, PodDisruptionBudgets for the matching service and Kafka, requests and limits from measurements
- [ ] Dashboards for engine, gateway, Kafka lag and JVM; alerts on consumer lag, missing engine heartbeat, p99 over threshold and pod restarts
- [ ] Runbook: start and stop, recovery from a checkpoint, journal rotation, one procedure per alert
- [ ] Load test: the crowd through Kafka plus Gatling against the gateway, stepped to saturation; tuned in the homelab, then run on EKS with the same scenario and manifests; throughput and p99 per step, two runs from clean state
- [ ] kind with the same manifests as the local demo stage

### F. Measurements

- [ ] Engine, layered: matching, plus ledger, plus WAL with fsync per batch, per record and off; throughput and p50, p99, p99.9; open loop with intended start time; two independent runs; bootstrap confidence intervals. Method in [benchmarking.md](benchmarking.md)
- [ ] Recovery with and without a checkpoint (B)
- [ ] Platform load test in the cloud (E)
- [ ] Latency budget in-process against through Kafka, one figure, extra
- [ ] Comparison table: exchange-core, CoinTossX, LMAX, TigerBeetle on durability, recovery, acknowledgement semantics and deployment

### G. Documentation

- [ ] User: running locally and in the cloud, trading, what the UI shows
- [ ] Programmer: `docs/`, ADRs, the engine boundary, codec, WAL and snapshot layouts, infrastructure
- [ ] Operations: the runbook (E)
- [ ] Thesis text and presentation

### Extras, in this order, only if time remains

1. Journal truncation and segment rotation
2. Conservation property test: per asset, available plus reserved equal accepted deposits, and reserved equals the open orders' reservations
3. Two stylized-facts figures
4. A private WebSocket instead of polling `GET /account`
5. AWS-managed observability (AMP, AMG) instead of the in-cluster pair
6. Type-level reservations: a reservation object the order carries, so a release without a reservation does not compile; the reserved counter (ADR-0015) already fail-stops it at runtime
7. A stalled book projection reports the book unavailable on its endpoint and stream; today it keeps serving its last state

### Further work: a thesis chapter, not built

Tape-store, replication and failover of the core, Disruptor on the hot path, perpetuals
and margin, LLM agents, manipulation detection, treasury, multi-region.

## 3. Cut order

1. Extras go without discussion.
2. Gatling gives way to the crowd as the only load generator.
3. ArgoCD gives way to `kubectl apply`; HPA and PDB give way to static replicas.
4. The market maker gives way to the zero-intelligence crowd alone.
5. Alerts shrink to consumer lag, heartbeat and p99.
6. AWS falls back to the demo on kind, as a last resort.

Never cut: the closed user loop, checkpointing with its measurement, DST minimal, user
documentation.

## 4. Schedule

| Period      | Goal                       | Deliverable                                                                                                                         | Hours  |
|-------------|----------------------------|-------------------------------------------------------------------------------------------------------------------------------------|--------|
| 20–31.10    | Formalities and layouts    | Advisor meeting 27.10, topic registration; golden bytes and layout freeze; `submitOffer` decision                                    | 15–25  |
| November    | Closing the exchange       | Gateway projections and endpoints, frontend, market maker; start of Terraform and EKS with `aws-up` and `aws-down`                  | 70–95  |
| December    | Cloud and checkpoint       | EKS complete with Strimzi, services, ingress, IRSA, ArgoCD, HPA, PDB, dashboards, alerts; checkpointing with the recovery measurement. Feature freeze 20.12 | 80–110 |
| 1–15.01     | Evidence and load          | DST minimal, JSON pinning, Gatling and the crowd in the cloud, engine measurement campaign on frozen code, runbook                   | 50–70  |
| 15–31.01    | Text                       | Full text, user and programmer documentation, comparison table, presentation; submission at least 7 days before the defense          | 40–60  |
| February    | Defense                    | Demo on kind locally, on AWS if the cluster is up                                                                                    | 15–25  |

Total 270–385 h. Layouts before implementation, code frozen before the measurement
campaign, each measurement run once, no new components beyond this list.

## 5. Design documents

| Document              | Content                                                                                                                           |
|-----------------------|-----------------------------------------------------------------------------------------------------------------------------------|
| engine boundary       | apply and facts out, price-time semantics, order types, ledger postings and NSF, codec, WAL and snapshot layouts, injectable clock, watermarks, offset idempotence, the single-writer shell; layouts from [architecture.md](architecture.md) |
| infrastructure        | AWS diagram, Terraform resources, GitOps flow, scaling policy, cost and how it stays at zero between sessions                    |
| DST scenarios         | the faults listed in §2 C, each with recovery and a model comparison                                                              |
| runbook               | the procedures listed in §2 E                                                                                                     |

Fixed-width codecs stay; protobuf is struck.

## 6. Thesis structure

1. Introduction: goal, motivation, the two pillars.
2. Review: exchange-core, CoinTossX, LMAX, TigerBeetle; Kafka, Strimzi and Kubernetes deployment patterns; positioning.
3. Requirements and use cases for user, bot and operator.
4. Architecture: engine, ledger, WAL, Kafka as a second durability layer, gateway projections, frontend, the engine boundary.
5. Market mechanics and the crowd.
6. Durability and recovery: WAL-before-match, watermarks, republish, checkpointing; DST as evidence.
7. Deployment and operations: EKS, Terraform, GitOps, autoscaling, observability, alerts, runbook.
8. Evaluation: method, engine measurements, recovery, cloud load test, comparison table, threats to validity.
9. User and programmer documentation.
10. Summary, limitations, further work.

## 7. Defense demo

A live market from the crowd, with chart, book, tape and counter. A user deposits from
the UI, places an order and sees it in the book and in the balance. Then `kill -9` on
the matching service: recovery from a checkpoint in front of the committee, with a
counter of records replayed since the checkpoint and the recovery time. The market
returns and the order is still in the book. A Grafana alert fires and clears. The last
slide shows recovery with and without a checkpoint and the Gatling results from the
homelab and EKS.

## 8. To settle with the advisor on 27.10

- Scope and title with the two pillars, before topic registration.
- Thesis language, length, submission and defense dates.
- Whether the engine boundary, the infrastructure description and the runbook satisfy programmer documentation, and how wide user documentation must be.
- Whether the comparison table plus measurements count as a comparison with other solutions.

## 9. Literature

| Area                     | Sources                                                                                                                                         |
|--------------------------|-------------------------------------------------------------------------------------------------------------------------------------------------|
| engines and durability   | exchange-core; CoinTossX (SoftwareX 2021); Fowler, The LMAX Architecture; Thompson et al., Disruptor; TigerBeetle; Mohan et al., ARIES; Petrov, Database Internals; Kleppmann, DDIA ch. 3, 7, 11; Pillai et al. (OSDI 2014); Rebello et al. (ATC 2020); FoundationDB on simulation testing |
| operations               | Beyer et al., Site Reliability Engineering; Burns and Ibryam, Kubernetes Patterns; EKS, Strimzi, ArgoCD and Gatling documentation; Monitoring with Prometheus |
| measurement method       | Kalibera and Jones (ISMM 2013); Georges et al. (OOPSLA 2007); Tene, How NOT to Measure Latency; Ousterhout (CACM 2018); Shipilëv, JVM Anatomy Quarks |
| market context           | Harris; Gode and Sunder (1993); Avellaneda and Stoikov (2008); ABIDES                                                                            |

## 10. Next steps

1. Advisor meeting on 27.10, then topic registration.
2. Golden bytes, then the layout freeze.
3. `submitOffer` decision.
4. AWS account with a Budgets cost alarm before the first cluster.
