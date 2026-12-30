# Card authorization architecture

[ADR 0004](../adr/0004-card-authorization-lifecycle.md) defines the card authorization lifecycle. The platform manages synthetic holds in its own ledger. Participants use their existing debit and credit endpoints during capture. Issuer-managed hold routing under the optional `CARD_AUTHORIZATION` capability is follow-up work from ADR 0004.

## Balances and lifecycle

An authorization increases the cardholder's reserved balance and reduces available balance by the same amount. Settled balance stays unchanged. A capture settles the captured amount and consumes that portion of the reservation. A final capture also releases any uncaptured remainder. Void and expiry release the remainder and preserve earlier settlements.

Each mutation requires an idempotency key. Replaying a completed request returns its original response and GET returns current state. A capture response includes the resulting transfer ID and state. A replacement capture after rejection uses a new key. A refund uses a sibling transfer with the captured transfer ID as its reference.

## Inspect a partial capture

For a synthetic USD 100.00 hold, send `{"amount":"40.00","finalCapture":false}` to `POST /api/v1/authorizations/{authorizationId}/capture` with a new `Idempotency-Key`. After successful settlement, `GET /api/v1/authorizations/{authorizationId}` should show `PARTIALLY_CAPTURED`, `capturedAmount` of 40, `remainingHold` of 60 and a transfer ID in `captureTransferIds`.

A void at this point releases 60 and preserves the settled 40. If the original capture had used `finalCapture: true`, it would already have released the remaining 60. Use the [API catalogue](../api-catalogue.md) for response codes and the [OpenAPI schemas](../../contract/finsim-v1.openapi.yaml) for request fields.

## Capture and recovery

FinSim commits a `PENDING` attempt and stable transfer ID before sending legs. Settlement ownership persists across short transactions via `V15__capture_settlement_owner.sql` ([#325](https://github.com/mhnuk2007/finsim/issues/325) / [#441](https://github.com/mhnuk2007/finsim/pull/441)), which adds `settlement_owner` (`UUID`), `settlement_boot` (`VARCHAR(64)`), and the `capture_owner_consistency` `CHECK` constraint on `authorization_captures` (requiring both columns to be `NULL` together, or both non-null with `outcome IN ('PENDING', 'UNKNOWN')` and a non-null `idempotency_key`). Settlement proceeds in three steps.

1. A short transaction claims the attempt with a fresh owner UUID and the current simulation boot ID. Same-process retries and resolvers wait for the worker outside the pool, then reread the result. Only a successful database claim permits participant work.
2. The worker persists transfer evidence in short transactions and calls participants outside them. The hold stays reserved. Competing captures and voids receive `409 RECONCILIATION_REQUIRED`. The virtual clock can mark expiry due during a call.
3. A final transaction locks and rechecks the authorization, verifies the run and transfer version under lock, and conditionally updates the attempt for the expected outcome, owner and boot. For a completed payment it posts one balanced `HOLD_CAPTURE` journal entry and updates the reservation. The outcome, any due expiry of the remainder and the first replay response commit together. A failed check rolls back the transaction.

For an `UNKNOWN` capture, use `POST /api/v1/transfers/{transactionId}/resolve`. The original capture key keeps returning the recorded response even after resolution. Use GET for the latest authorization. An interrupted `IN_PROGRESS` transfer goes through `UNKNOWN` and participant status checks with the original leg identities. A terminal transfer can be visible before finalization. If that transaction failed, a retry or resolution can finish the hold from persisted evidence without sending the legs again. A confirmed debit with a rejected credit still requires reversal.

On failure a worker can release only its own claim. No elapsed timeout or virtual clock advance can displace a slow worker. Recovery follows the single-deployment assumption in [ADR 0005](../adr/0005-simulation-snapshot-reset-restore.md). If the process exited or could not release its claim, stop the previous process before restarting. Resolve by the original transfer ID on the new boot. The new worker can reclaim the abandoned attempt in its original run.

See the [four-connection capture experiment](capture-pool.md) for measurements and reproduction steps.

## Virtual time and simulation runs

Authorization expiry uses virtual time. Database audit timestamps use wall time. FinSim reads virtual time before opening authorization transactions and schedules timers after commit. Clock callbacks check the run, the deadline, and the hold state. Capture and void also enforce expiry on access.

Snapshots include open authorizations and their completed capture links. Restore creates the holds in the new run using the reservations already restored by the ledger, and schedules fresh callbacks against that run. Reset starts with no active authorizations. Snapshot creation returns `409 RECONCILIATION_REQUIRED` while a capture is unsettled.
