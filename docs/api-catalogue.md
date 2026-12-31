# FinSim Canonical API Endpoint Catalogue

> **Status & Source of Truth:** This catalogue is the contributor index across both FinSim HTTP surfaces (`finsim/v1` and `/api/v1`). For **implemented** v1 contract details, [`contract/finsim-v1.openapi.yaml`](../contract/finsim-v1.openapi.yaml) is authoritative (if this page and the OpenAPI spec disagree, the OpenAPI spec wins). Everything marked **`[Proposed]`** or **`[Planned]`** does **not** exist on `main` yet and is subject to ADR review before implementation.

## Status Taxonomy

| Badge | Meaning |
|---|---|
| **`[Implemented]`** | Implemented in `finsim-api` / `finsim-registry` (or sample participants for `/finsim/v1/*`) and verified by tests on `main`. |
| **`[Contract only]`** | Defined in [`contract/finsim-v1.openapi.yaml`](../contract/finsim-v1.openapi.yaml) ahead of runtime implementation in subsequent phases. |
| **`[Proposed]`** | Endpoint shape proposed in an open or newly accepted ADR (`docs/adr/`); not yet in OpenAPI or implemented on `main`. |
| **`[Planned]`** | Tracked Milestone 2, Milestone 3, or Horizon roadmap item without an accepted implementation on `main` yet. |

---

## Governance, ADR & Security Rules

### When an ADR Is Required ([`CONTRIBUTING.md`](../CONTRIBUTING.md#when-you-need-an-adr))

Per [`CONTRIBUTING.md`](../CONTRIBUTING.md), an **Architecture Decision Record** under `docs/adr/` (templated from [`docs/adr/0000-template.md`](adr/0000-template.md) and subject to the 7-day comment period in [`GOVERNANCE.md`](../GOVERNANCE.md)) is **required** before changing any of:

1. The `finsim/v1` participant contract (endpoints, fields, error codes, or semantics).
2. Payment or other aggregate state machines (states or allowed transitions).
3. Module boundaries (enforced by ArchUnit).
4. Any rule listed under **Locked rules** in [`docs/roadmap.md`](roadmap.md#7-locked-rules).

### Security & Hosted `prod` Guards ([`SECURITY.md`](../SECURITY.md))

- **Local-sandbox authentication boundary:** Per [`SECURITY.md`](../SECURITY.md), FinSim has **no user accounts or RBAC**. Hosted `prod` deployments guard administrative registry/fault routes behind an optional operator bearer token (`FINSIM_ADMIN_TOKEN`), while synthetic transfer, resolve, and ATM withdrawal endpoints remain open and must not be exposed to untrusted networks if a public shared sandbox is unacceptable.
- **`prod` profile SSRF protection ([`application-prod.yml`](../finsim-api/src/main/resources/application-prod.yml)):** `finsim.registry.allow-private-addresses` defaults to `false` (`FINSIM_REGISTRY_ALLOW_PRIVATE_ADDRESSES=false`), blocking RFC 1918, loopback, CGNAT (`100.64.0.0/10`), IPv6 ULA (`fc00::/7`), and link-local cloud metadata addresses (`169.254.169.254`, `fe80::/10`) while allowing only explicit `FINSIM_REGISTRY_INTERNAL_HOSTS` (see [`docs/deployment-oracle-cloud.md`](deployment-oracle-cloud.md)).
- **`prod` simulation-control guard ([ADR 0003](adr/0003-virtual-clock-api-and-control-guard.md), [ADR 0005](adr/0005-simulation-snapshot-reset-restore.md)):** `finsim.simulation.control-enabled` defaults to `true` locally and `false` in `prod` (`FINSIM_SIMULATION_CONTROL_ENABLED=false`). `SimulationControlGuard` rejects mutating simulation-control endpoints (`POST /api/v1/clock/advance`, `POST /api/v1/simulations/snapshots`, `POST /api/v1/simulations/snapshots/{snapshotId}/restore`, and `POST /api/v1/simulations/reset`) with `403 SIMULATION_CONTROL_DISABLED` when disabled.
- **Hosted mutating-endpoint & Cockpit guards ([#177](https://github.com/mhnuk2007/finsim/issues/177)):** `AdminGuardInterceptor` enforces two `prod`-default-`false` toggles—`finsim.platform.admin-enabled` (`FINSIM_PLATFORM_ADMIN_ENABLED`) for registry mutations (`POST /api/v1/networks`, `POST /api/v1/institutions`, `PATCH /api/v1/institutions/{id}`, `POST /api/v1/networks/{networkId}/members`, `DELETE /api/v1/networks/{networkId}/members/{institutionId}`) and `finsim.platform.fault-injection-enabled` (`FINSIM_PLATFORM_FAULT_INJECTION_ENABLED`) for fault mutations (`POST /api/v1/faults`, `DELETE /api/v1/faults`, `DELETE /api/v1/faults/{faultId}`)—returning `403 ADMIN_DISABLED` unless an operator supplies `Authorization: Bearer $FINSIM_ADMIN_TOKEN` (minimum 32 characters). Web Cockpit token/read-only `prod` mode shipped in [`#214`](https://github.com/mhnuk2007/finsim/issues/214)/[`#274`](https://github.com/mhnuk2007/finsim/pull/274) and CLI `--admin-token` / `FINSIM_ADMIN_TOKEN` shipped in [`#280`](https://github.com/mhnuk2007/finsim/issues/280)/[`#388`](https://github.com/mhnuk2007/finsim/pull/388); hosted-demo transfer rate limits/DB cleanup ([`#281`](https://github.com/mhnuk2007/finsim/issues/281)) remain tracked as `#177` follow-ups.

---

## 1. Participant Contract (`/finsim/v1/*`)

Implemented by **external participant institutions** (e.g., `samples/bank-java`, `samples/bank-python`, `samples/bank-node`, `samples/bank-go`, `samples/atm-java`, or custom services in any language) and invoked **outbound** by FinSim (`ParticipantClient`). FinSim never reads or writes a participant's database directly.

### 1.1 Mandatory Core (Every Institution)

| Method & Path | Status | HTTP Statuses | Purpose & Contract Notes |
|---|---|---|---|
| `GET /finsim/v1/institution/health` | `[Implemented]` | `200` | Liveness/readiness and supported contract versions. Specified in [`contract/finsim-v1.openapi.yaml`](../contract/finsim-v1.openapi.yaml). |
| `GET /finsim/v1/institution/capabilities` | `[Implemented]` | `200` | Declares `institutionType` (`BANK`, `MERCHANT`, `PAYMENT_GATEWAY`, `ATM`, `CUSTOM`), `capabilities`, and supported ISO currencies. FinSim routes only to declared capabilities. |
| `POST /finsim/v1/payments` | `[Implemented]` | `201`, `200`, `400`, `409`, `422` | Apply a single `DEBIT` or `CREDIT` leg (`provenance: SYNTHETIC`). Requires `Idempotency-Key` (8–128 chars): identical replay returns `200`, conflicting payload returns `409 IDEMPOTENCY_CONFLICT`, business rejection returns `422` with `reasonCode`. |
| `GET /finsim/v1/payments/{transactionId}?leg=DEBIT\|CREDIT` | `[Implemented]` | `200`, `400`, `404` | Authoritative leg status (`ACCEPTED`, `COMPLETED`, or `REJECTED`; participants **never** return `UNKNOWN`). Used by `POST /api/v1/transfers/{transactionId}/resolve` per [ADR 0001](adr/0001-resolving-unknown-transfers.md). |

### 1.2 Capability-Gated Optional Extensions

FinSim routes to these endpoints **only** when the participant advertises the matching capability in `GET /finsim/v1/institution/capabilities`:

| Capability | Method & Path | Status | HTTP Statuses | Purpose & Contract Notes |
|---|---|---|---|---|
| `CASH_DISPENSE` | `POST /finsim/v1/atm/dispenses` | `[Implemented]` | `201`, `200`, `400`, `409`, `422` | Execute physical cash dispense at an ATM participant ([ADR 0002](adr/0002-atm-participant-and-partial-dispense.md), `#33`/`#251`). Requires `Idempotency-Key`. Returns `DISPENSED`, `PARTIALLY_DISPENSED`, `NOT_DISPENSED`, or `DIAGNOSTICS_PENDING`. |
| `CASH_DISPENSE` + `STATUS_QUERY` | `GET /finsim/v1/atm/dispenses/{transactionId}` | `[Implemented]` | `200`, `404` | Query physical dispense outcome (`DIAGNOSTICS_PENDING` when unsettled; `404 LEG_NOT_FOUND` if never received). |
| `ACCOUNT_INQUIRY` | `GET /finsim/v1/accounts/{accountReference}/balance` | `[Contract only]` | `200`, `400`, `404`, `500` | Optional, capability-gated, read-only participant book balance inquiry ([ADR 0009](adr/0009-optional-account-inquiry-capability.md), `#171`). Reuses `Money`/`Provenance` with exactly 8 fractional digits (`"0.00000000"`). No `Idempotency-Key`; never used to resolve `UNKNOWN`. `400 INVALID_REQUEST`, `404 ACCOUNT_NOT_FOUND`, `500 INTERNAL_ERROR` (including unexpected negative balance). Contract-only in Phase 1; registry/sample/verifier implementations follow in subsequent PRs. |
| `CARD_AUTHORIZATION` | Card authorization / void / expiry participant extension | `[Proposed]` | — | Optional capability-gated issuer hold lifecycle defined in accepted [ADR 0004](adr/0004-card-authorization-lifecycle.md) (`#204` / `#261`). Platform-managed card holds are `[Implemented]` in section 2.6 (`#296`); captures execute via standard sibling `Transfer` legs (`POST /finsim/v1/payments`). |

> [!IMPORTANT]
> **Contract boundary:** Never place platform orchestration, settlement, dispute, reversal, or refund resources under `/finsim/v1/*` (no `/finsim/v1/transfers`, `/finsim/v1/reversals`, `/finsim/v1/refunds`, or `/finsim/v1/settlements`). Reversals, ATM unfulfilled-amount compensations, and card refunds all execute as `POST /finsim/v1/payments` legs. Local sample helper routes such as `/sample/accounts` (`samples/bank-java`) and `/sample/cassettes*` or `/sample/faults` (`samples/atm-java`) are sample utilities only—not part of the `finsim/v1` contract.

---

## 2. Platform / Network API (`/api/v1/*`): Implemented

Implemented by FinSim (`finsim-registry` and `finsim-api`) and called by developers, `finsim-cli`, and the Web Cockpit (`web/`). All routes below exist on `main` and are documented in [`contract/finsim-v1.openapi.yaml`](../contract/finsim-v1.openapi.yaml).

### 2.1 Registry & Discovery (`finsim-registry`)

Registration and network administration calls use natural-key idempotency instead of an `Idempotency-Key` header (see [`docs/registry.md`](registry.md)).

### Idempotency and retry summary

The `Idempotency-Key` header is operation-specific; an ignored header does not make an operation replay-safe.

| Operation | `Idempotency-Key` | Retry guidance |
|---|---|---|
| `POST /api/v1/networks/{networkId}/transfers` | Required, 8–128 characters | Replaying the identical payload with the original key in the same run returns `200`, unless the original transfer is `UNKNOWN` or stale `IN_PROGRESS`, which return `409 RECONCILIATION_REQUIRED`; resolve the original transfer before retrying. A changed payload returns `409 IDEMPOTENCY_CONFLICT`. |
| `POST /api/v1/networks/{networkId}/atm/withdrawals` | Required | Reuse the original key for the withdrawal and reconcile an uncertain result. |
| Authorization authorize/capture/void routes | Required | Reuse the original key and authorization identity; reconcile uncertain captures before further capture or void actions. |
| `POST /api/v1/faults` | Ignored; no replay key | Repeated requests create fault-rule decisions separately. Verify the active rule list or remove duplicates instead of assuming retry idempotency. |
| Registry create/register/member mutations | Not required; natural keys or existing resource IDs provide identity | An identical create/member operation may return the existing resource or `200`/`204`; conflicting definitions return `409`/`400` according to the route. |
| Clock advance and snapshot/restore/reset mutations | No `Idempotency-Key` contract | Reconcile lifecycle status and return codes after a lost response; do not treat a transport timeout as a rollback. |

Transfers and ATM withdrawals share a key namespace within each simulation run. Reusing a key across these operations returns `409 IDEMPOTENCY_CONFLICT` in either order, even when the payment fields match. For a retry of the same operation, equivalent amounts such as `10.00` and `10.00000000` match. A new run can reuse the key.

The catalogue also records route-specific status codes below. An `Idempotency-Key` on a route without a documented replay guarantee is not an implementation contract.

| Method & Path | Status | HTTP Statuses | Purpose & Notes |
|---|---|---|---|
| `POST /api/v1/institutions` | `[Implemented]` | `201`, `200`, `400`, `403`, `409` | Register an institution (identical repeat returns `200`; conflicting definition returns `409 INSTITUTION_ALREADY_EXISTS`; private `baseUrl` checks enforced; `403 ADMIN_DISABLED` when registry administration is disabled without `adminBearer`). |
| `GET /api/v1/institutions` | `[Implemented]` | `200` | List all registered institutions sorted by `id`. |
| `GET /api/v1/institutions/{id}` | `[Implemented]` | `200`, `404` | Inspect one registered institution (`404 INSTITUTION_NOT_FOUND`). |
| `PATCH /api/v1/institutions/{id}` | `[Implemented]` | `200`, `400`, `403`, `404` | Update status between `ACTIVE` and `SUSPENDED`; subsequent routing checks enforce the status (`404 INSTITUTION_NOT_FOUND`, `403 ADMIN_DISABLED` without `adminBearer`). |
| `POST /api/v1/networks` | `[Implemented]` | `201`, `200`, `400`, `403`, `409` | Create a custom network (`#205`/`#252`; `sandbox-v1` scheme; identical trimmed `name` + currency set returns `200`; conflict returns `409 NETWORK_ALREADY_EXISTS`; `403 ADMIN_DISABLED` when registry administration is disabled without `adminBearer`). |
| `GET /api/v1/networks` | `[Implemented]` | `200` | List all networks sorted by `id`. |
| `GET /api/v1/networks/{networkId}` | `[Implemented]` | `200`, `404` | Inspect one network, including `memberIds`, `currencies`, and `scheme`. |
| `GET /api/v1/networks/{networkId}/directory` | `[Implemented]` | `200`, `404` | Dynamic participant directory discovery (active members, `baseUrl`s, declared capabilities). |
| `POST /api/v1/networks/{networkId}/members` | `[Implemented]` | `200`, `400`, `403`, `404` | Add an institution to a network (idempotent; `403 ADMIN_DISABLED` when registry administration is disabled without `adminBearer`). |
| `DELETE /api/v1/networks/{networkId}/members/{institutionId}` | `[Implemented]` | `204`, `403`, `404` | Remove a network membership without deleting the institution or transfer history (`404 MEMBER_NOT_FOUND` or `NETWORK_NOT_FOUND`, `403 ADMIN_DISABLED` without `adminBearer`). |

### 2.2 Transfers & Orchestration (`TransferController`)

| Method & Path | Status | HTTP Statuses | Purpose & Notes |
|---|---|---|---|
| `POST /api/v1/networks/{networkId}/transfers` | `[Implemented]` | `201`, `200`, `400`, `404`, `409` | Supply `Idempotency-Key`. A new transfer returns `201` even if its state is `REJECTED`. Check `reasonCode` for routing or capability failures. An unknown network returns `404`. The same key and payload within the run return `200` unless the transfer is `UNKNOWN` or stale `IN_PROGRESS` past `finsim.transfer.stale-in-progress-after` (default `PT30S`), which return `409 RECONCILIATION_REQUIRED` until resolved. A changed payload returns `409 IDEMPOTENCY_CONFLICT`. Inspect the returned state. |
| `GET /api/v1/transfers` | `[Implemented]` | `200`, `400` | List transfers for the active or specified simulation run with network, state, and institution filters and pagination. Pages are cut by offset: a transfer added or removed between two requests can repeat or hide a row. To notice that, start each later page on the last row of the page before (advance `offset` by `limit - 1`); if its first transfer is another one, start again from `offset=0`. See [ADR 0008](adr/0008-paginated-transfer-history-api.md). |
| `GET /api/v1/transfers/{transactionId}` | `[Implemented]` | `200`, `404` | Fetch current transfer state (`CREATED`, `ACCEPTED`, `IN_PROGRESS`, `COMPLETED`, `REJECTED`, `UNKNOWN`) and stage history. |
| `GET /api/v1/transfers/{transactionId}/trace` | `[Implemented]` | `200`, `404` | Fetch append-only execution trace (stages, outbound participant calls, injected faults, optional `virtualAt`, and `TIME_ADVANCED` events). |
| `POST /api/v1/transfers/{transactionId}/resolve` | `[Implemented]` | `200`, `404`, `409` | Query institutions/ATMs to reconcile an `UNKNOWN` transaction, or claim a stale `IN_PROGRESS` one past `finsim.transfer.stale-in-progress-after` (default `PT30S`), per [ADR 0001](adr/0001-resolving-unknown-transfers.md) / [ADR 0002](adr/0002-atm-participant-and-partial-dispense.md). A fresh `IN_PROGRESS` transfer returns `409` as too early to reclaim; an already terminal transfer returns its existing result. Inspect the returned state. Retries are blocked (`409 RECONCILIATION_REQUIRED`) until resolved. |

### 2.3 ATM Withdrawals (`AtmWithdrawalController`)

| Method & Path | Status | HTTP Statuses | Purpose & Notes |
|---|---|---|---|
| `POST /api/v1/networks/{networkId}/atm/withdrawals` | `[Implemented]` | `201`, `200`, `400`, `404`, `409` | Orchestrate an ATM withdrawal (`DEBIT` issuing bank, `CASH_DISPENSE` at ATM terminal, compensating `CREDIT` on unfulfilled amount; requires `Idempotency-Key`; `#33`/`#251`). |
| `GET /api/v1/atm/withdrawals/{transactionId}` | `[Implemented]` | `200`, `404` | Inspect requested/dispensed/unfulfilled amounts, hardware state, reconciliation flags, and adjustment transaction link. |
| `POST /api/v1/atm/withdrawals/{transactionId}/confirmations` | `[Implemented]` | `200`, `400`, `404`, `409` | Deliver idempotent physical `DISPENSE_STATUS_CONFIRMED` notification; conflicting outcome returns `409 ATM_CONFLICTING_OUTCOME` without duplicate compensation. |

### 2.4 Fault Injection (`FaultController`)

A lost reply is a behavior of `TIMEOUT`. To simulate a credit that reaches bank-b but loses its acknowledgement, send this JSON to `POST /api/v1/faults` on a local sandbox before the transfer. The response contains a generated `faultId`. Omit `behavior` to simulate a request lost before processing.

```json
{
  "target": "bank-b",
  "type": "TIMEOUT",
  "stage": "CREDIT",
  "behavior": "RESPONSE_LOST_AFTER_PROCESSING",
  "times": 1
}
```

The [Quickstart](quickstart.md#local-recovery) creates the same rule via the CLI. Choose one method to avoid registering overlapping rules.

| Method & Path | Status | HTTP Statuses | Purpose & Notes |
|---|---|---|---|
| `POST /api/v1/faults` | `[Implemented]` | `201`, `400`, `403` | Register a fault rule (`DELAY`, `TIMEOUT`, `DUPLICATE_DELIVERY`), optionally scoped by `stage`, `behavior` (`BEFORE_PROCESSING` default, or `RESPONSE_LOST_AFTER_PROCESSING` for `TIMEOUT`), `times`, and deterministic PRNG `seed` (`403 ADMIN_DISABLED` when `finsim.platform.fault-injection-enabled=false` without `adminBearer`). |
| `GET /api/v1/faults` | `[Implemented]` | `200` | List active fault rules in [evaluation order](contract-v1.md#overlapping-fault-rules). |
| `DELETE /api/v1/faults` | `[Implemented]` | `204`, `403` | Atomically remove all active fault rules and reset PRNG evaluator state (`#193`/`#266`; `403 ADMIN_DISABLED` without `adminBearer`). |
| `DELETE /api/v1/faults/{faultId}` | `[Implemented]` | `204`, `403`, `404` | Remove one fault rule by `faultId` (`403 ADMIN_DISABLED` without `adminBearer`). |

### 2.5 Virtual Clock & Simulation Control (`VirtualClockController`, `SimulationController`)

| Method & Path | Status | HTTP Statuses | Purpose & Notes |
|---|---|---|---|
| `GET /api/v1/clock` | `[Implemented]` | `200` | Inspect current `virtualNow`, `baseline`, `pendingEvents`, and `controlEnabled` flag (`#173`/`#256`, [ADR 0003](adr/0003-virtual-clock-api-and-control-guard.md)). |
| `POST /api/v1/clock/advance` | `[Implemented]` | `200`, `400`, `403`, `409`, `500` | Advance virtual business time by strictly XOR `advanceBy` (ISO-8601 duration) or `advanceTo` (UTC instant), draining due scheduled callbacks. Guarded by `SimulationControlGuard` (`403 SIMULATION_CONTROL_DISABLED`); rejects overlapping lifecycle drains (`409 SIMULATION_BUSY`) and `FAILED_RESTORE` (`500 SIMULATION_RESTORE_FAILED`). |
| `POST /api/v1/simulations/snapshots` | `[Implemented]` | `201`, `400`, `403`, `409`, `500` | Capture a named simulation state snapshot (virtual clock, fault rules, per-rule PRNG state, and ledger balances/holds) under exclusive quiescence (`#32`, [ADR 0005](adr/0005-simulation-snapshot-reset-restore.md)). Scheduled clock callbacks are boot-scoped in memory (`422 SNAPSHOT_INCOMPATIBLE` across restarts). |
| `POST /api/v1/simulations/snapshots/{snapshotId}/restore` | `[Implemented]` | `200`, `400`, `403`, `404`, `409`, `422`, `500` | Verify SHA-256 checksum & `bootId` and restore a saved snapshot into a fresh `simulationRunId` (`404 SNAPSHOT_NOT_FOUND`, `422 SNAPSHOT_INCOMPATIBLE` / `SNAPSHOT_INTEGRITY_FAILED`, `409 SIMULATION_BUSY`, `500 SIMULATION_RESTORE_FAILED`, or `500 INTERNAL_ERROR` when it failed before the commit and the active run is unchanged). |
| `POST /api/v1/simulations/reset` | `[Implemented]` | `200`, `403`, `409`, `500` | Reset virtual clock, clear fault rules, and open baseline ledger balances against `FIXTURE_EQUITY` in a fresh `simulationRunId` (also recovers from `FAILED_RESTORE`). Guarded by `SimulationControlGuard`. |
| `GET /api/v1/simulations/status` | `[Implemented]` | `200` | Read-only active `activeRunId`, `lifecycleStatus`, `bootId`, `virtualNow`, `inFlightOperations`, `draining`, and `controlEnabled`. |

### 2.6 Card Authorizations (`AuthorizationController`)

Sibling aggregate to `Transfer` with lifecycle `AUTHORIZED -> PARTIALLY_CAPTURED -> CAPTURED | VOIDED | EXPIRED` (shipped in `#204` / `#296` per accepted [ADR 0004](adr/0004-card-authorization-lifecycle.md); see [`docs/architecture/authorizations.md`](architecture/authorizations.md) and [`docs/roadmap.md`](roadmap.md#6-card-authorization-model-m2)):

| Method & Path | Status | HTTP Statuses | Purpose & Notes |
|---|---|---|---|
| `POST /api/v1/authorizations` | `[Implemented]` | `201`, `200`, `400`, `409`, `422`, `500` | Place a platform-managed hold (`reserved_balance` via `LedgerService.placeHold`, `settled_balance` untouched; `expiresAt` scheduled on `VirtualClock`; requires `Idempotency-Key`; `#204`/`#296`). |
| `GET /api/v1/authorizations/{authorizationId}` | `[Implemented]` | `200`, `404` | Inspect hold state, authorized, captured, voided, and remaining amounts, expiry timestamp, and linked completed capture `transactionId`s in the active run. |
| `POST /api/v1/authorizations/{authorizationId}/capture` | `[Implemented]` | `200`, `400`, `404`, `409`, `422`, `500` | Capture full or partial amount (over-capture rejected with `422`), emitting one `HOLD_CAPTURE` entry and linked `Transfer` (`409 RECONCILIATION_REQUIRED` while an `UNKNOWN` capture awaits `/resolve`; requires `Idempotency-Key`). |
| `POST /api/v1/authorizations/{authorizationId}/void` | `[Implemented]` | `200`, `400`, `404`, `409`, `500` | Release remaining uncaptured hold (`VOIDED`), keeping earlier settled captures intact (requires `Idempotency-Key`). |

> **Refunds convention:** Card refunds create a sibling refund `Transfer` referencing the captured `transactionId` (`POST /api/v1/networks/{networkId}/transfers`), rather than introducing a separate `/api/v1/refunds` or `/finsim/v1/refunds` endpoint.

*(Platform observability & documentation routes outside `/api/v1`: `/actuator/health`, `/actuator/info`, `/v3/api-docs`, and `/swagger-ui`.)*

---

## 3. Platform / Network API (`/api/v1/*`): Planned & Proposed (Milestone 2)

The endpoints below are **not yet implemented** on `main` and are excluded from `contract/finsim-v1.openapi.yaml` until their implementing PRs land.


### 3.2 Double-Entry Ledger Read APIs (`#172`, Accepted ADR 0006)

The double-entry ledger core (`accounts`, `journal_entries`, `journal_postings` in `V9__double_entry_ledger.sql`, `NUMERIC(22, 8)` fixed-point precision, and `simulation_run_id` run scoping) is implemented (`#28`/`#258`; see [`docs/architecture/ledger.md`](architecture/ledger.md)). The read-only HTTP endpoints are specified in accepted [ADR 0006](adr/0006-ledger-read-api.md) (`#260`) and ready for `#172` implementation:

| Method & Path | Status | Tracking | Notes |
|---|---|---|---|
| `GET /api/v1/ledger/balances` | `[Proposed]` | `#172` / [ADR 0006](adr/0006-ledger-read-api.md) (`#260`) | Query materialized account balances (`settledBalance`, `reservedBalance`, `availableBalance`, `NUMERIC(22, 8)`) filtered by `simulationRunId`, `institutionId`, `accountReference`, and `currency`. |
| `GET /api/v1/ledger/accounts/{institutionId}/{accountReference}/entries` | `[Proposed]` | `#172` / [ADR 0006](adr/0006-ledger-read-api.md) (`#260`) | Paginated append-only journal entries/postings for canonical composite account `(institutionId, accountReference, currency)`. |
| `GET /api/v1/ledger/transactions/{transactionId}` | `[Proposed]` | `#172` / [ADR 0006](adr/0006-ledger-read-api.md) (`#260`) | Balanced `JournalEntry` rows and postings linked to `transactionId`. |

> **Canonical naming note:** Account ledger reads live exclusively under `/api/v1/ledger/...` keyed by `(institutionId, accountReference)` + `currency`. Do **not** add duplicate `/api/v1/accounts/...` endpoints.

> **Canonical naming note:** Always use plural **`/api/v1/simulations/*`** (not singular `/api/v1/simulation/*`) — implemented in section 2.5 per [ADR 0005](adr/0005-simulation-snapshot-reset-restore.md) (`#32`).

---

## 4. Platform / Network API (`/api/v1/*`): Milestone 3 & Horizon

All M3 and Horizon routes are **`[Planned]`** and require an ADR before implementation:

| Domain | Canonical Path Family | Status | Design Notes |
|---|---|---|---|
| Disputes & Chargebacks (M3) | `POST /api/v1/disputes`, `GET /api/v1/disputes/{disputeId}`, `POST /api/v1/disputes/{disputeId}/represent` | `[Planned]` | Sibling aggregate referencing a captured/completed `Transfer`; never mutates the original payment ([`docs/roadmap.md`](roadmap.md#7-locked-rules)). Deadlines schedule on `VirtualClock`. |
| Reconciliation & Replay (M3) | `POST /api/v1/reconciliation`, `GET /api/v1/reconciliation/{reportId}` | `[Planned]` | Statement matching and break classification against FinSim's synthetic records, plus live recording replay. |
| Clearing & Net Settlement (Horizon) | `/api/v1/settlements`, `/api/v1/clearing/*` | `[Planned]` | Multilateral netting and settlement cycle orchestration inside `finsim-api` (never added to the mandatory `/finsim/v1/*` participant contract). |

---

## 5. Canonical Conventions Summary (Drift Prevention)

| Rule / Convention | Canonical Choice | Avoid |
|---|---|---|
| Participant core | 4 mandatory endpoints under `/finsim/v1/*`; extensions must be capability-gated | Adding `/reversals`, `/transfers`, `/settlements`, `/refunds` to `/finsim/v1/*` |
| Simulation snapshots & reset | Plural `/api/v1/simulations/{snapshots,snapshots/{snapshotId}/restore,reset,status}` guarded by `SimulationControlGuard` | Singular `/api/v1/simulation/*` or `?snapshotId=` query restore |
| Ledger HTTP reads | `/api/v1/ledger/balances`, `/api/v1/ledger/accounts/{institutionId}/{accountReference}/entries`, `/api/v1/ledger/transactions/{transactionId}` | Duplicate `/api/v1/accounts/...` paths or single-field account IDs |
| Monetary precision | String decimal, `BigDecimal`, SQL `NUMERIC(22, 8)` | `float`, `double`, or reduced SQL scale |
| Flyway migrations | Sequential after `V18__add_account_inquiry_capability.sql` (`V19+`) | Colliding version numbers across PRs |
| Hosted `prod` safety | `finsim.simulation.control-enabled=false`, `finsim.platform.admin-enabled=false`, `finsim.platform.fault-injection-enabled=false`, `finsim.registry.allow-private-addresses=false` | Unprotected admin, fault, or clock/snapshot mutations in `prod` |
