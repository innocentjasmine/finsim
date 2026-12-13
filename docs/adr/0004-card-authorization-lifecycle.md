# ADR 0004: Card Authorization Lifecycle (`authorize`, `capture`, `void`, `expiry`)

- **Status:** Accepted
- **Date:** 2026-12-06
- **Deciders:** @mhnuk2007, @innocentjasmine
- **Comment period ends:** 2026-12-13

## Context

[Section 6 of `docs/roadmap.md`](../roadmap.md#6-card-authorization-model-planned-for-m2) commits FinSim Milestone 2 to a two-phase **Card Authorization** lifecycle separating initial funds reservation (**authorize**) from financial movement (**capture**), cancellation (**void**), and virtual-time expiration (**expiry**). Issue [#204](https://github.com/mhnuk2007/finsim/issues/204) tracks this capability alongside Web Cockpit visualization ([#213](https://github.com/mhnuk2007/finsim/issues/213)).

The prerequisites from Milestone 1 and early Milestone 2 are now in place or specified:

1. **Double-entry ledger & holds (`#28` / `#258`):** `accounts` in Flyway `V9__double_entry_ledger.sql` already includes `settled_balance`, non-negative `reserved_balance` (`NUMERIC(22, 8)`), `simulation_run_id` run-scoping, and atomic `LedgerService.placeHold`, `releaseHold`, and `captureHold` operations enforcing `available + reserved == settled`.
2. **Deterministic virtual clock (`#27`, `#173` / `#256`):** `VirtualClock` (`finsim-sim`) and `/api/v1/clock*` (`io.github.mhnuk2007.finsim.simulation`) allow business expiration timestamps (`expiresAt`) to trigger deterministically without wall-clock `Thread.sleep`.
3. **Snapshot & run-scoped reset (`#32` / [ADR 0005](0005-simulation-snapshot-reset-restore.md)):** Active simulation state must track `simulation_run_id` and plug into ADR 0005's additive `SnapshotParticipant` contract when `#32` lands.
4. **External institution boundary (`docs/roadmap.md` §7):** *FinSim never mutates an external institution's data* and *routes only to declared capabilities*. Existing Milestone 1 sample banks (`bank-a`, `bank-b`) only declare `ACCOUNT_DEBIT`, `ACCOUNT_CREDIT`, and `STATUS_QUERY`.

Per `CONTRIBUTING.md`, introducing a new aggregate state machine, capability extension, database tables, and `/api/v1/authorizations*` OpenAPI routes requires an accepted ADR first.

Related work: [#28](https://github.com/mhnuk2007/finsim/issues/28) / [#258](https://github.com/mhnuk2007/finsim/pull/258), [#172](https://github.com/mhnuk2007/finsim/issues/172) ([ADR 0006 (#260)](https://github.com/mhnuk2007/finsim/pull/260)), [#173](https://github.com/mhnuk2007/finsim/issues/173) ([ADR 0003](0003-virtual-clock-api-and-control-guard.md)), [#174](https://github.com/mhnuk2007/finsim/issues/174) ([api-catalogue.md](../api-catalogue.md)), [#177](https://github.com/mhnuk2007/finsim/issues/177), [#32](https://github.com/mhnuk2007/finsim/issues/32) ([ADR 0005](0005-simulation-snapshot-reset-restore.md)), [#204](https://github.com/mhnuk2007/finsim/issues/204), [#213](https://github.com/mhnuk2007/finsim/issues/213).

## Decision

### 1. `Authorization` Sibling Aggregate & State Machine (`finsim-core`)

Introduce `Authorization` and `AuthorizationState` as a **sibling aggregate** to `Transfer` in `io.github.mhnuk2007.finsim.core` (never adding hold states into `TransferState`):

```text
AUTHORIZED ──▶ PARTIALLY_CAPTURED ──▶ CAPTURED   (remainingHold == 0)
    │                  │
    ├──────────────────┴────────────▶ VOIDED     (remainingHold released)
    └──────────────────┴────────────▶ EXPIRED    (VirtualClock >= expiresAt; remainingHold released)
```

- **Exact monetary conservation (`NUMERIC(22, 8)` / `BigDecimal` scale 8):**
  - `authorizedAmount > 0`
  - `capturedAmount >= 0` (initially `0`)
  - `voidedAmount >= 0` (initially `0`, records explicitly voided or expired uncaptured remainder)
  - `remainingHold = authorizedAmount - capturedAmount - voidedAmount >= 0`
  - Terminal states (`CAPTURED`, `VOIDED`, `EXPIRED`) always satisfy `remainingHold == 0` and `capturedAmount + voidedAmount == authorizedAmount`.
- **Over-capture policy:** `allowOverCapture` defaults to `false` (configurable per request only when explicitly permitted; rejected with `422` when `false` and `captureAmount > remainingHold`).
- **Refunds:** Refunds never mutate `Authorization` or add a custom `/finsim/v1/refunds` endpoint; a refund is a normal sibling `Transfer` referencing the captured `Transfer` ID with its own `Idempotency-Key`.

### 2. Ledger Exposure & Double-Entry Hold Accounting

`AuthorizationService` delegates all monetary reservations and releases atomically to `LedgerService`:

1. **Authorize:** Places an authorization hold via `LedgerService.placeHold(simulationRunId, cardholderAccount, authorizedMoney)`.
   - Increases `accounts.reserved_balance`, decreasing `available_balance = settled_balance - reserved_balance`.
   - Leaves `settled_balance` unchanged (`available + reserved == settled`).
   - If `availableBalance < authorizedAmount`, rejects authorization cleanly (no hold or authorization row created; `422` / `AM04` insufficient available balance).
2. **Capture (Full or Partial):**
   - Captures `captureAmount` (`0 < captureAmount <= remainingHold`; defaults to `remainingHold` if omitted). Optional `finalCapture` boolean (`false` by default): when `finalCapture=true` or `captureAmount == remainingHold`, any uncaptured remainder is also released and state moves directly to `CAPTURED`; otherwise state moves to `PARTIALLY_CAPTURED` while retaining `remainingHold - captureAmount` reserved.
   - **Participant settlement before `captureHold` & single-entry accounting:** The linked settlement `Transfer` executes participant `DEBIT`/`CREDIT` legs *before* committing `LedgerService.captureHold(...)` and explicitly suppresses `TransferOrchestrator`'s default `STANDARD` journal entry so ledger accounting is recorded **once** via `HOLD_CAPTURE` (`DEBIT cardholder`, `CREDIT merchant`, `captureAmount`)—preventing double-posting (`STANDARD` + `HOLD_CAPTURE`). If participant settlement returns `REJECTED` or `TIMED_OUT` (`UNKNOWN`), the authorization hold stays intact (neither dropped prematurely nor mismatched against `HOLD_CAPTURE`) and may be resolved, retried, or voided cleanly.
3. **Void:** Explicitly cancels the remaining uncaptured hold (`remainingHold > 0`), releasing `remainingHold` via `LedgerService.releaseHold(...)`, recording `voidedAmount += remainingHold`, and moving to `VOIDED`. Any earlier partial captures stay settled.
4. **Expiry:** Releases `remainingHold` via `LedgerService.releaseHold(...)`, recording `voidedAmount += remainingHold`, and moving to `EXPIRED`.

### 3. Participant Contract & Capability Gating (`/finsim/v1`)

To honor **Locked Rule 1** (*FinSim never mutates an external institution's data*) and **Locked Rule 2** (*Institutions declare capabilities; FinSim routes only to what they declare*) without breaking Milestone 1 sample banks:

- **Default (Platform-Managed Holds for M1/M2 Banks):** When the issuing bank declares standard `ACCOUNT_DEBIT` + `ACCOUNT_CREDIT` (without external hold management), FinSim manages the authorization reservation solely inside FinSim's own ledger (`accounts.reserved_balance`) and executes participant settlement over existing `POST /finsim/v1/payments` (`DEBIT` / `CREDIT`) when **capture** runs (suppressing duplicate `STANDARD` journal emission in favor of `HOLD_CAPTURE` per §2.2). External bank state is never mutated directly.
- **Optional External Hold Capability (`Capability.CARD_AUTHORIZATION`):** Reserve an additive `CARD_AUTHORIZATION` capability in `finsim-registry` (and Flyway capability `CHECK` constraint) for future/custom issuer participants that expose `/finsim/v1/authorizations` (`POST /holds`, `/capture`, `/void`, `STATUS_QUERY`). When an issuer declares `CARD_AUTHORIZATION`, FinSim routes hold lifecycle calls exclusively through the `ParticipantClient` SSRF-guarded HTTP adapter with idempotency keys and `UNKNOWN` resolution parity; when not declared, FinSim handles holds locally in FinSim's ledger as above.
- Merchant / acquirer target validation requires an active member in `networkId` (e.g., `MERCHANT`, `PAYMENT_GATEWAY`, or `BANK` declaring `ACCOUNT_CREDIT` for capture settlement), rejecting missing capability/membership with standard routing/capability errors.

### 4. `VirtualClock` Expiry, Two Clocks Rule, and `SnapshotParticipant` (#32)

- **Virtual business expiration (`expiresAt`):** Authorize requests accept an optional `ttl` (ISO-8601 `Duration`, positive) or `expiresAt` (`Instant > virtualClock.now()`, mutually exclusive), defaulting to `PT168H` (7 virtual days) when omitted.
- **Deterministic trigger + lazy fence + deadlock-free lock ordering:**
  - On creation, `AuthorizationService` schedules a `VirtualClock` callback at `expiresAt` carrying `(authorizationId, simulationRunId)` so `POST /api/v1/clock/advance` (`#173`) transitions eligible holds to `EXPIRED` deterministically without wall-clock pollers.
  - Because `DiscreteVirtualClock` holds its internal `ReentrantLock` while running scheduled callbacks during `advanceBy`/`advanceTo`, mutating authorization endpoints (`/authorizations`, `/capture`, `/void`) **must** read `virtualClock.now()` *before* opening PostgreSQL transactions/row locks and invoke `virtualClock.schedule(...)` (or cancel handles) *after* database commit, handling already-elapsed `expiresAt` cleanly. Never acquiring `DiscreteVirtualClock`'s lock inside an active database transaction guarantees zero AB-BA deadlocks between `DiscreteVirtualClock.lock` and PostgreSQL row locks (`VirtualClock` lock -> DB row lock order only).
  - Because `VirtualClock` callbacks may arrive concurrently or after a `#32` run reset, the expiry handler ignores callbacks whose `simulationRunId` is no longer active and verifies under lock that the authorization is still `AUTHORIZED` or `PARTIALLY_CAPTURED` with `virtualClock.now() >= expiresAt`.
  - Any explicit `/capture` or `/void` call arriving when `virtualClock.now() >= expiresAt` performs the lazy `EXPIRED` transition and hold release first, then rejects the capture/void with HTTP `409` (`AUTHORIZATION_EXPIRED`).
- **Two Clocks Rule:** Database `created_at`/`updated_at` and outbound latency metrics continue using wall-clock `Clock` (`TransferConfiguration`), while `expiresAt` and ledger/trace `virtualAt` use `VirtualClock`.
- **ADR 0005 (`#32`) `SnapshotParticipant` Readiness:** All `authorizations`, `authorization_captures`, and `authorization_events` rows are scoped by `simulation_run_id`. Once `#32` merges, `Authorization` will register an additive `SnapshotParticipant` storing active open holds (`id`, `remainingHold`, `expiresAt`) and re-registering `VirtualClock` expiry handles upon restore.

### 5. Platform HTTP Endpoints, Idempotency & Hosted `prod` Guard (`contract/finsim-v1.openapi.yaml`)

| Method | Path | Behavior & Status Codes |
| :--- | :--- | :--- |
| `POST` | `/api/v1/authorizations` | Requires `Idempotency-Key`. Places hold via `LedgerService` and schedules `VirtualClock` expiry. Returns `201 Created` (`200` on idempotent replay; `409 IDEMPOTENCY_CONFLICT` on body mismatch; `422` on insufficient funds / capability mismatch). |
| `GET` | `/api/v1/authorizations/{authorizationId}` | Read-only view of authorization state, `authorizedAmount`, `capturedAmount`, `voidedAmount`, `remainingHold`, `expiresAt`, linked capture transfers, and `provenance: "SYNTHETIC"`. Returns `200` or `404 NOT_FOUND`. |
| `POST` | `/api/v1/authorizations/{authorizationId}/capture` | Requires `Idempotency-Key`. Captures partial or full amount (`finalCapture` optional), releases `captureAmount (+ remainder)`, writes `HOLD_CAPTURE` entry + linked `Transfer`, returns `200` (`404`, `409`, or `422` on terminal/expired/over-capture). |
| `POST` | `/api/v1/authorizations/{authorizationId}/void` | Requires `Idempotency-Key`. Releases `remainingHold` and transitions to `VOIDED`. Returns `200` (`404` or `409` when already terminal/expired). |

- **Idempotency & Concurrency:** Every mutating endpoint requires `Idempotency-Key` (8..128 chars) scoped to `(simulation_run_id, idempotency_key)` (for `/capture` and `/void`, scoped per `(simulation_run_id, authorization_id, idempotency_key)`). Concurrent requests against the same `Authorization` serialize safely via optimistic locking (`@Version`) / deterministic row locking matching `Transfer` and `LedgerService`.
- **New `ApiErrorCode`s:** Add `AUTHORIZATION_NOT_FOUND` (or reuse `NOT_FOUND` + specific `AUTHORIZATION_ALREADY_TERMINAL`, `AUTHORIZATION_EXPIRED`, `OVER_CAPTURE_NOT_ALLOWED`, `INSUFFICIENT_AVAILABLE_BALANCE`) registered identically in `ApiErrorCode`, OpenAPI `Error.properties.code.examples`, and `ErrorCodeContractTest`.
- **Hosted `prod` guard (`#173`, `#177`):** `GET /api/v1/authorizations/{authorizationId}` is always readable. Advancing virtual time to trigger expiry via `POST /api/v1/clock/advance` is already gated by `SimulationControlGuard` (`finsim.simulation.control-enabled=false` in `prod`), while registry/fault admin writes use `AdminGuardInterceptor` (`#177` / `#262`, `finsim.platform.admin-enabled` / `finsim.platform.fault-injection-enabled`). Mutating `/api/v1/authorizations*` endpoints mirror `POST /api/v1/networks/{networkId}/transfers` (remaining runnable for sandbox/demo scenarios unless explicitly added to `AdminGuardInterceptor`).

### 6. Spring Modulith Boundary & Schema Migration

- Add a dedicated top-level Spring Modulith module `io.github.mhnuk2007.finsim.authorization` (public API + `...internal` JPA repositories + `...web` controller/exception handler), keeping `repositoriesLiveInInternalPackages` and `ModularityTests` green.
- Add Flyway migration at the next free sequential version on `main` (checking `V9`+ once `#172` and `#32` sequence numbers settle) creating `authorizations`, `authorization_captures`, `authorization_events`, and updating registry capability `CHECK` constraints if `CARD_AUTHORIZATION` is added.

## Alternatives considered

| Option | Why not |
| :--- | :--- |
| Model card authorizations as extra states inside `TransferState` (`AUTHORIZED`, `CAPTURED`, `VOIDED`, `EXPIRED`) | Violates Roadmap §5/§6 ("sibling aggregate to Transfer") and pollutes M1 transfer state machine / ADR 0001 recovery guarantees where `Transfer` only models immediate push legs. |
| Require all 4 M1 sample banks (Java/Python/Node/Go) to implement `/finsim/v1/holds` before #204 ships | Creates an unnecessary 4-repo/4-runtime barrier to Milestone 2 hold/capture/expiry testing when FinSim's own double-entry ledger already models `reserved_balance` cleanly; optional `Capability.CARD_AUTHORIZATION` leaves M1 participants intact while leaving a clean protocol hook for future external hold participants. |
| Expire holds via a periodic wall-clock `@Scheduled` background poller | Violates Roadmap Correction 5 ("Two Clocks Rule") and breaks deterministic replay under `VirtualClock.advanceBy(...)` / `POST /api/v1/clock/advance`. |
| Permit `POST /api/v1/authorizations/{id}/refund` mutating `Authorization` | Violates Roadmap §6 ("Refund: a new transfer referencing the captured one, with its own idempotency key and lifecycle") and ledger immutability. |

## Consequences

- **Easier:** Completes the remaining committed Milestone 2 domain pillar (`#204`), directly unblocks Web Cockpit `#213` (Card Authorization flow visualizer), and proves end-to-end integration across `finsim-core`, `finsim-sim` (`VirtualClock`), and `LedgerService` (`#28`).
- **Harder / riskier:** Coordinating lazy expiry on `/capture`/`/void` alongside scheduled `VirtualClock` callbacks and concurrent optimistic-locking retries requires enforcing strict `VirtualClock` lock -> PostgreSQL row lock ordering (reading `virtualClock.now()` before transactions begin and scheduling after commit) so expiry callbacks never deadlock with `POST /api/v1/clock/advance`, plus gating `captureHold` behind participant `DEBIT`/`CREDIT` completion without double-posting.
- **Migration / docs:** Implementation PR will add the next sequential Flyway migration, update `contract/finsim-v1.openapi.yaml`, `ErrorCodeContractTest`, `OpenApiDocumentationTests`, [docs/api-catalogue.md](../api-catalogue.md), [docs/database.md](../database.md), [docs/roadmap.md](../roadmap.md), and `docs/architecture/authorizations.md`.
- **Locked rules touched:** Preserves Locked Rules 1, 2, 3, 5, 6, 7, 9, and 10 along with Roadmap Correction 5 ("Two Clocks Rule"). Leaves M1 `/finsim/v1/*` participant endpoints backward-compatible.

## Verification

- **OpenAPI / Contract checks:** Spectral OpenAPI lint (`contract/finsim-v1.openapi.yaml`), `ErrorCodeContractTest`, and `OpenApiDocumentationTests` pass.
- **Module & Architecture checks:** `ModularityTests` and `ArchitectureRulesTests` (`repositoriesLiveInInternalPackages` and `noFloatingPointInLedger`) pass.
- **Unit & Property-Based (`jqwik`) Tests (`finsim-core` & `finsim-api`):**
  - Arbitrary partial-capture sequences prove `0 <= capturedAmount`, `0 <= voidedAmount`, `remainingHold == authorizedAmount - capturedAmount - voidedAmount`, over-capture is rejected by default, double-capture past `CAPTURED` / `VOIDED` / `EXPIRED` fails cleanly with `409`, and no floating-point math is introduced.
- **PostgreSQL 17 Testcontainers & Scenario Integration Tests (`#204` implementation PR):**
  - **Full & partial capture:** Authorize `$200`, capture `$80` (`PARTIALLY_CAPTURED`, `remainingHold = $120`), capture `$120` (`CAPTURED`, `remainingHold = $0`), verify linked `Transfer`s and `LedgerService.auditRunBalances(...)` reports 0 discrepancies.
  - **Void after partial capture:** Authorize `$200`, capture `$60`, void (`VOIDED`, `remainingHold = $0`), verify `$140` reservation released back to `availableBalance` while `$60` settlement stays intact.
  - **Deterministic VirtualClock expiry:** Authorize with `PT2H` TTL, advance clock via `POST /api/v1/clock/advance` past `expiresAt`, verify state transitions to `EXPIRED`, `reservedBalance` returns to `0`, and subsequent `/capture` or `/void` returns `409 AUTHORIZATION_EXPIRED`.
  - **Idempotency & concurrency:** Duplicate `Idempotency-Key` replays cleanly; conflicting body returns `409 IDEMPOTENCY_CONFLICT`; parallel `/capture` + `/void` calls serialize safely via optimistic locking without over-capturing or creating negative `reservedBalance`.
- **Full suite:** `.\scripts\verify.ps1` / `./gradlew spotlessCheck build` passes with DCO sign-off.
