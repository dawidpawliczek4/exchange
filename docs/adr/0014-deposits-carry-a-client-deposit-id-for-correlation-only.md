# ADR-0014: Deposits carry a client-chosen `clientDepositId` for correlation only

Status: accepted · Date: 2026-10-17

## Context

The gateway's deposit endpoint answered 202 with an empty body. The deposit command and
both deposit events carried no id, so a client could not tell which `DepositAccepted`
answered its request.

Real venues key every incoming transfer by an outside id, such as an on-chain txid or a
payment provider's id, and refuse a second credit with it. Here a deposit is a faucet with
no outside source, so no such id exists.

Three variants were considered:
- no id, with the balance as the only signal;
- an id for correlation, as `clientOrderId` is for orders;
- an id as an idempotency key, deduplicated in the ledger forever.

## Decision

`DepositCommand`, `DepositAccepted`, `DepositRejected` and the WAL deposit record carry an
8-byte `clientDepositId` right after `userId`. The engine echoes it and keeps no state for
it.

There is no uniqueness check and no idempotency. Two deposits with the same id both
credit. This matches orders ([ADR-0008](0008-order-acknowledgements-and-client-order-id.md))
and Binance: after a timeout the outcome is unknown, and the client looks the id up before
it retries. Kafka redelivery needs no id, because the WAL offset watermark already drops it.

The gateway accepts an optional `clientDepositId`. When the client omits it, the gateway
generates one below 2^53, as for orders. The 202 response always returns the id.

## Consequences

- The client can match every deposit outcome to its request.
- The layouts grow: the command from 18B to 26B, both events and the WAL record from 34B
  to 42B. Existing journals and topics must be wiped once.
- A retried deposit can credit twice. For a faucet that is harmless and deliberately
  given up.
- A lookup by id needs the account projection planned in the gateway to keep deposit history by
  id, not only balances.
- The crowd deposits with fixed ids per bot.
