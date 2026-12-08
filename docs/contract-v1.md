# The `finsim/v1` contract

> **Status: Milestone 1 contract (`contract/finsim-v1.openapi.yaml`).** The machine-readable OpenAPI 3.1 spec is [`contract/finsim-v1.openapi.yaml`](../contract/finsim-v1.openapi.yaml) (Spectral-linted in CI, with full transfer and fault `400`/`404`/`409` error response schemas completed in [#182](https://github.com/mhnuk2007/finsim/pull/182)). If this page and the spec disagree, the spec wins. Changes to the contract require an ADR (see [CONTRIBUTING.md](../CONTRIBUTING.md)). For the full cross-milestone index distinguishing implemented endpoints from proposed and planned M2/M3 routes, see [docs/api-catalogue.md](api-catalogue.md).

See the [API catalogue](api-catalogue.md) for the implemented registry routes.

## The idea

An **institution** is any service you build (a bank, merchant, or gateway) in any language. To join a FinSim network it implements a small HTTP/JSON API, the **participant contract**. FinSim calls that API to move money legs, and exposes its own **network API** for developers and the CLI.

```
developer / CLI ──► FinSim network API ──► participant contract ──► your institution
                        (orchestrates, records, injects faults)
```

FinSim never reads or writes your database. It only knows what your institution tells it through the contract.

## Participant contract (you implement)

| Endpoint | Purpose |
|---|---|
| `GET /finsim/v1/institution/health` | Liveness and supported contract versions |
| `GET /finsim/v1/institution/capabilities` | What you support (`ACCOUNT_DEBIT`, `ACCOUNT_CREDIT`, `STATUS_QUERY`, `CASH_DISPENSE`) and currencies |
| `POST /finsim/v1/payments` | Apply one leg, `DEBIT` or `CREDIT`, of a transfer |
| `GET /finsim/v1/payments/{transactionId}?leg=...` | Report the status of a leg (used to resolve `UNKNOWN`) |
| `POST /finsim/v1/atm/dispenses` | *(Capability-gated: `CASH_DISPENSE`)* Physically dispense cash at an ATM participant ([ADR 0002](adr/0002-atm-participant-and-partial-dispense.md)) |
| `GET /finsim/v1/atm/dispenses/{transactionId}` | *(Capability-gated: `CASH_DISPENSE` + `STATUS_QUERY`)* Report physical dispense hardware state and amounts |

## Network API (FinSim implements)

| Endpoint | Purpose |
|---|---|
| `POST /api/v1/networks/{networkId}/transfers` | Start a transfer |
| `POST /api/v1/networks/{networkId}/atm/withdrawals` | Start an ATM withdrawal (`DEBIT` + `CASH_DISPENSE` + compensating `CREDIT`) |
| `GET /api/v1/atm/withdrawals/{transactionId}` | Inspect ATM hardware state, dispensed/unfulfilled amounts, and adjustment link |
| `POST /api/v1/atm/withdrawals/{transactionId}/confirmations` | Deliver an ATM dispense confirmation notification (detects conflicts with `409 ATM_CONFLICTING_OUTCOME`) |
| `GET /api/v1/transfers/{transactionId}` | State and stage history |
| `GET /api/v1/transfers/{transactionId}/trace` | Every stage, call, and injected fault |
| `POST /api/v1/transfers/{transactionId}/resolve` | Resolve an `UNKNOWN` transfer (supports both bank transfers per [ADR 0001](adr/0001-resolving-unknown-transfers.md) and ATM withdrawals per [ADR 0002](adr/0002-atm-participant-and-partial-dispense.md)) |
| `POST/GET/DELETE /api/v1/faults`, `DELETE /api/v1/faults/{faultId}` | Manage or atomically clear fault rules (`403 ADMIN_DISABLED` on mutating calls when disabled in `prod`) |
| `POST /api/v1/institutions` | Register an institution (see [docs/registry.md](registry.md); `403 ADMIN_DISABLED` when disabled in `prod`) |
| `GET /api/v1/institutions` | List registered institutions |
| `GET /api/v1/institutions/{id}` | Inspect an institution |
| `PATCH /api/v1/institutions/{id}` | Suspend or reactivate an institution (`403 ADMIN_DISABLED` when disabled in `prod`) |
| `POST /api/v1/networks` | Create a custom network (idempotent by `id`: `201` created, `200` matching replay, `409 NETWORK_ALREADY_EXISTS` on conflict; `403 ADMIN_DISABLED` when disabled in `prod`) |
| `GET /api/v1/networks` | List networks |
| `GET /api/v1/networks/{networkId}` | Inspect a network and its member institutions |
| `GET /api/v1/networks/{networkId}/directory` | Dynamic participant directory discovery (active members, base URLs, declared capabilities) |
| `POST /api/v1/networks/{networkId}/members` | Join an institution to a network (`403 ADMIN_DISABLED` when disabled in `prod`) |
| `DELETE /api/v1/networks/{networkId}/members/{institutionId}` | Remove an institution from a network (`403 ADMIN_DISABLED` when disabled in `prod`) |
| `GET /api/v1/clock` | Inspect virtual clock state (`virtualNow`, `baseline`, `pendingEvents`, `controlEnabled`) |
| `POST /api/v1/clock/advance` | Deterministically advance virtual business time (`advanceBy` XOR `advanceTo`; `403 SIMULATION_CONTROL_DISABLED` when disabled in `prod`) |

## Rules that always apply

1. **Idempotency.** Every mutating call carries an `Idempotency-Key` header. Same key and same body returns the original response (200). Same key and a different body returns `409 IDEMPOTENCY_CONFLICT`. A missing key returns `400`.
2. **`transactionId` is not a credential.** It identifies a transfer; it never authorizes anything.
3. **Money is a decimal string plus a currency** (`"100.00"`, `"USD"`), never a floating-point number.
4. **Participants report only what they know.** A leg status is `ACCEPTED`, `COMPLETED`, or `REJECTED`. A participant never reports `UNKNOWN`.
5. **`UNKNOWN` belongs to FinSim.** When a call to a participant times out, FinSim marks the transfer `UNKNOWN` (never `REJECTED`). It then blocks retries (`409 RECONCILIATION_REQUIRED`) until `resolve` has asked each institution what actually happened.
6. **Rejection reason codes vs. API error codes.** A transfer rejected during orchestration is not an HTTP error: it is returned as a `Transfer` with `state: REJECTED` and a domain `reasonCode` (using ISO 20022 reason codes like `AC04`, `AM04`, `DUPL`, or FinSim platform codes like `FINSIM_TIMEOUT`), with `emittedBy` specifying `FINSIM`, `SOURCE`, or `DESTINATION`. Conversely, HTTP 4xx/5xx responses return the `Error` schema with machine-readable API error codes (`INVALID_REQUEST`, `MISSING_IDEMPOTENCY_KEY`, `IDEMPOTENCY_CONFLICT`, `RECONCILIATION_REQUIRED`, `TRANSFER_NOT_RESOLVABLE`, `NOT_FOUND`, `NETWORK_NOT_FOUND`, `NETWORK_ALREADY_EXISTS`, `INVALID_INSTITUTION`, `INSTITUTION_NOT_FOUND`, `INSTITUTION_ALREADY_EXISTS`, `NOT_A_MEMBER`, `INSTITUTION_SUSPENDED`, `ADMIN_DISABLED`, `CAPABILITY_NOT_SUPPORTED`, `SIMULATION_CONTROL_DISABLED`). `ADMIN_DISABLED` (403) is returned by guarded administrative routes in hosted `prod` deployments when no valid admin bearer token is sent (see [SECURITY.md](../SECURITY.md)). `CAPABILITY_NOT_SUPPORTED` is also a transfer `reasonCode`: as an HTTP error it comes from the registry (422); as a `reasonCode` it is a rejection, not an HTTP error.
7. **Everything is `SYNTHETIC`.** Requests and responses carry `"provenance": "SYNTHETIC"`.

## Transfer states

```
CREATED → ACCEPTED → IN_PROGRESS → COMPLETED   (terminal)
                                 → REJECTED    (terminal, reason code required)
                                 → UNKNOWN     (not terminal; resolves to COMPLETED or REJECTED)
```

## Example: a transfer where the destination times out

1. `POST /api/v1/networks/sandbox/transfers` with `Idempotency-Key: t-001`.
2. FinSim sends `DEBIT` to `bank-a`; it answers `COMPLETED`.
3. FinSim sends `CREDIT` to `bank-b`; the call times out (a fault rule, or a real outage).
4. The transfer becomes `UNKNOWN` with `pendingAction: RETRY_CREDIT`. Retrying returns `409 RECONCILIATION_REQUIRED`.
5. `POST /api/v1/transfers/{id}/resolve` asks `bank-b` for the leg's status:
   - If it already applied the credit, the transfer becomes `COMPLETED`.
   - If it never received the call (`404`), FinSim re-sends the same `CREDIT` with the same `Idempotency-Key` once, then re-evaluates.
   - If it definitively rejected the credit, FinSim reverses the debit with a new `CREDIT` leg to `bank-a` (`transactionId` `<id>-rev`, `reversalOf` set). The transfer becomes `REJECTED` once the reversal completes.
   - If `bank-b` cannot be reached, the transfer stays `UNKNOWN`; call `resolve` again later.

The full decision table, and why FinSim never reverses on a timeout alone, is in [ADR 0001](adr/0001-resolving-unknown-transfers.md).

## Versioning

`finsim/v1` is versioned independently from the platform. Until `1.0`, breaking changes are allowed but need an ADR and a changelog entry. After `1.0`, a deprecation policy with an overlap period for the previous version applies.
