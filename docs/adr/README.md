# Architecture Decision Records

Numbered, immutable records of load-bearing decisions. A superseded decision gets a new
ADR pointing back, not an edit. Records marked *backfilled* document decisions made
before the log existed.

Topics were renamed in 2026-10 (`orders.commands` → `commands`, `market.events` →
`events.market`, `account.events` → `events.account`); ADR bodies keep the names current at
their decision date.

| ADR                                                                     | Decision                                                                                                                                                | Status                                                                                 |
|-------------------------------------------------------------------------|---------------------------------------------------------------------------------------------------------------------------------------------------------|----------------------------------------------------------------------------------------|
| [0001](0001-ledger-in-hot-path.md)                                      | Ledger (balances) in the engine hot path                                                                                                                | accepted                                                                               |
| [0002](0002-single-writer-wal-before-match.md)                          | Single-writer engine with WAL-before-match                                                                                                              | accepted (backfilled)                                                                  |
| [0003](0003-kafka-stays-on-order-path.md)                               | Kafka stays on the order path                                                                                                                           | accepted (backfilled)                                                                  |
| [0004](0004-two-durability-layers.md)                                   | Two durability layers: Kafka log + engine WAL                                                                                                           | accepted (backfilled); "known gap" consequence superseded by ADR-0006                  |
| [0005](0005-nsf-verdict-at-apply.md)                                    | NSF verdict at apply — rejected attempts reach the WAL                                                                                                  | accepted                                                                               |
| [0006](0006-recovery-republishes-unpublished-events.md)                 | Recovery republishes events lost before the producer flush; feed topics are ordered prefixes                                                            | accepted; `seq` stamping and watermark filtering moved to the translator by ADR-0009   |
| [0007](0007-candles-from-trades-tape-in-timescaledb.md)                 | Candles computed by TimescaleDB from a raw trades tape; the gateway stores trades, not aggregates                                                       | accepted                                                                               |
| [0008](0008-order-acknowledgements-and-client-order-id.md)              | Orders acknowledged privately (`OrderAccepted`/`OrderRejected`) and addressed by a client-chosen id unique among open orders                            | accepted                                                                               |
| [0009](0009-engine-emits-facts-wire-is-a-projection.md)                 | Engine emits domain facts; the matching-service translates them into wire events and stamps a per-stream `seq`                                          | accepted                                                                               |
| [0010](0010-public-feed-is-anonymous-market-by-order.md)                | Public feed `events.market` is an anonymous market-by-order (L3) stream: trades by order id, `OrderAdded`, `OrderDeleted`                               | accepted                                                                               |
| [0011](0011-private-stream-is-self-sufficient.md)                       | Private stream `events.account` is sufficient on its own: whole order in `OrderAccepted`, per-party `OrderFilled`, `OrderCancelled`, deposit quantities | accepted; its "still missing" list closed by ADR-0012                                  |
| [0012](0012-market-orders-expire-and-balances-are-published.md)         | Market orders are IOC and expire visibly (`OrderExpired`), malformed orders are `INVALID_ORDER`, `BalanceChanged` per touched balance per command       | accepted; "available only" and "up to three balances per trade" superseded by ADR-0015 |
| [0013](0013-engine-core-is-a-pure-function-of-wal-records.md)           | The engine core (`Engine`) is a pure function of WAL records → facts; `OrderService` is only its single-writer shell                                    | accepted                                                                               |
| [0014](0014-deposits-carry-a-client-deposit-id-for-correlation-only.md) | Deposits carry a client-chosen `clientDepositId` for correlation only; no uniqueness, no idempotency                                                    | accepted                                                                               |
| [0015](0015-reserved-in-wallet.md)                                      | `BalanceChanged` carries the reserved balance next to the available one; the wallet keeps a reserved counter per asset                                  | accepted                                                                               |
| [0016](0016-checkpoint-is-a-snapshot-taken-by-the-writer.md)            | A checkpoint is a snapshot the writer takes at a batch boundary, kept as one checksummed file                                                           | accepted                                                                               |
| [0017](0017-self-trade-prevention-mode-travels-with-the-order.md)       | An order that meets its own user's resting order cancels that order, expires, or both; the mode travels with the order                                  | accepted                                                                               |
| [0018](0018-eks-secrets-come-from-secrets-manager.md)                   | On EKS an operator copies secrets from AWS Secrets Manager into Kubernetes; the homelab keeps a local file                                              | accepted                                                                               |

## Template

```markdown
# ADR-NNNN: <decision as a statement>

Status: proposed | accepted | superseded by ADR-MMMM · Date: YYYY-MM-DD

## Context
What forces are at play; what variants were considered.

## Decision
What was chosen, stated actively.

## Consequences
What becomes easier, what becomes harder, what is deliberately given up.
```
