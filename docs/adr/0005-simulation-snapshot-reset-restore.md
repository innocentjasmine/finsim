# ADR 0005: Simulation Snapshot, Reset and Restore Engine

- **Status:** Accepted
- **Date:** 2026-12-06
- **Deciders:** @mhnuk2007
- **Comment period ends:** 2026-12-13

## Context

Issue [#32](https://github.com/mhnuk2007/finsim/issues/32) proposes a simulation snapshot, reset and restore engine. It is needed to return the simulation to a known deterministic state between scenarios, support repeatable verification and enable Cockpit workflows ([#201](https://github.com/mhnuk2007/finsim/issues/201), [#210](https://github.com/mhnuk2007/finsim/issues/210)) without restarting the application.

Simulation state is spread across modules and mixes persistent and in-memory components. The following constraints apply:

1. **Append-only ledger.** The ledger planned in [#28](https://github.com/mhnuk2007/finsim/issues/28) uses immutable journal entries and postings (database rules reject `UPDATE` and `DELETE`). A restore must not delete, truncate or rewrite them.
2. **Trace integrity.** Transfers and traces stay available for audit. Every execution has a distinct `simulationRunId`.
3. **Deterministic identifiers.** The scenario engine ([#26](https://github.com/mhnuk2007/finsim/issues/26)) derives `transactionId` and `idempotencyKey` from `(seed, stepIndex)` via `DeterministicIdGenerator`, and `ScenarioHttpAdapter` sends that deterministic `Idempotency-Key` to `finsim-api`. Replaying a scenario in a shared PostgreSQL database reproduces identical `idempotency_key` values, which collide with `V1__baseline.sql`'s global `UNIQUE` constraint on `transfers.idempotency_key` unless scoped by run.
4. **Virtual clock.** The clock ([#27](https://github.com/mhnuk2007/finsim/issues/27)) holds in-memory state, including scheduled `Runnable` callbacks. Its restore must validate ownership before it mutates state.
5. **Module boundaries.** The coordinator must stay free of Spring and JPA. Spring and persistence adapters belong in `finsim-api`, following the `io.github.mhnuk2007.finsim.simulation` module boundary established in [ADR 0003](0003-virtual-clock-api-and-control-guard.md).
6. **Control-plane exposure.** `/api/v1/*` is unauthenticated. Destructive operations must use the shared simulation-control guard (`finsim.simulation.control-enabled`) from ADR 0003.
7. **Deployment scope.** One FinSim deployment backed by PostgreSQL. Distributed snapshots, multi-tenancy and cross-environment export are out of scope.

The engine must coordinate ledger lineage, virtual time, faults, deterministic random state and in-flight work without pretending that a PostgreSQL transaction can atomically commit in-memory state.

Related work: [#22](https://github.com/mhnuk2007/finsim/issues/22) (fault injection), [#26](https://github.com/mhnuk2007/finsim/issues/26), [#27](https://github.com/mhnuk2007/finsim/issues/27), [#28](https://github.com/mhnuk2007/finsim/issues/28), [#32](https://github.com/mhnuk2007/finsim/issues/32), [#33](https://github.com/mhnuk2007/finsim/issues/33), [#173](https://github.com/mhnuk2007/finsim/issues/173), [#174](https://github.com/mhnuk2007/finsim/issues/174), [#204](https://github.com/mhnuk2007/finsim/issues/204) (authorization holds, ADR 0004), [ADR 0002](0002-atm-participant-and-partial-dispense.md), [ADR 0003](0003-virtual-clock-api-and-control-guard.md).

## Decision

We will implement a run-scoped simulation lifecycle with coordinated snapshot, reset and restore operations.

### D1. Simulation runs and append-only ledger lineage

Every execution has a unique `simulationRunId`. Journal entries, postings, account projections, transfers, ATM withdrawals and their compensating adjustments (from Flyway V8 / `#33`), and execution traces carry it.

- **Key uniqueness vs. primary keys:** Internal `transfers.id` remains a globally unique UUID primary key (preserving foreign keys from `transfer_stages`, `transfer_trace_events`, and `atm_withdrawals` without widening every child primary key), while run-generated external/deterministic uniqueness constraints—`transfers.idempotency_key`, any optional deterministic `client_transaction_id`, and derived adjustment keys such as `finsim:adjustment:<id>:reversal`—are scoped to `(simulation_run_id, key)` so `(seed, stepIndex)` identifiers can be reused cleanly across runs.
- **Registry data is configuration, not run state.** Institutions, networks and memberships (including custom networks from `#252`) are not run-scoped and survive reset and restore. The baseline fixture (D6) may reference them but does not recreate them. This is tracked as an open question below.

A reset or restore creates a new run. It never deletes or truncates historical journal entries, postings, transfers or traces.

A new run's balances are established by balanced **opening journal entries** against a dedicated `FIXTURE_EQUITY` account, balanced per currency per batch. Per run, `settled balance = total credits - total debits` always holds, and no code path writes balances without postings.

Current-state queries resolve against the active run. Historical records stay queryable by run ID.

**Fault rules are not run-scoped.** The `fault_rules` table holds mutable operational configuration. A reset or restore replaces its contents, and `FaultEvaluator`'s in-memory PRNG state and remaining `times` counters are restored with it. Audit history comes from immutable trace events (`FAULT_INJECTED`).

**Persisted run state.** A single-row `simulation_state` table holds the active run ID and a lifecycle status (`ACTIVE`, `RESTORE_PENDING`, `FAILED_RESTORE`). New-run creation, opening entries and the pointer update commit in one transaction. The in-memory pointer is derived from it.

**Application startup.** The clock, PRNG positions and fault evaluator are in-memory and cannot be resumed after a restart. On startup, while holding the lifecycle advisory lock (D3), FinSim creates a fresh baseline run and ends the previous active run. A run left `RESTORE_PENDING` is marked ended-abnormally and logged. This makes crash recovery automatic: persisted lifecycle status exists for diagnostics, not for resuming. If baseline initialization fails, startup **fails fast** and the application does not become ready.

Reset cost should depend on the number of fixture accounts, not ledger size. The sub-50ms target is an optimization objective to be evaluated by benchmark, not an assumed guarantee.

### D2. Framework-independent snapshot participants

The coordinator uses a participant contract:

```java
interface SnapshotParticipant<S> {
  String id();

  int stateVersion();

  S capture();

  Prepared prepareRestore(S state);

  void commit(Prepared prepared);

  void abort(Prepared prepared);
}
```

The exact shape of `Prepared` may be refined during implementation. The lifecycle guarantees are:

- `capture()` returns the participant's state under the coordinator's consistency boundary.
- `prepareRestore()` validates and builds restored state without mutating live state.
- `commit()` activates prepared state and must be infallible and minimal, preferably a reference swap. Anything that can fail belongs in `prepareRestore()`.
- `abort()` discards prepared state.

Participants are discovered through an explicit list, so later additions (for example authorization holds from `#204`) need no coordinator change.

The coordinator and contract live in `finsim-sim` with no Spring or JPA dependency. `finsim-api` provides the Spring adapter inside `io.github.mhnuk2007.finsim.simulation`, which supplies the **transaction boundary** and persistence. The coordinator never calls Spring transaction APIs or another module's repositories, and database work goes through module-owned services.

### D3. Lifecycle locking and quiescence

- Snapshot, reset and restore take the exclusive lifecycle lock. Mutating simulation work takes the shared side.
- Lock order is fixed: **lifecycle lock, then virtual clock lock.** `POST /api/v1/clock/advance` (`#173`) takes the shared lifecycle lock first.
- Before reset or restore, the coordinator pauses sweepers and simulation timers, rejects new mutating operations with `SIMULATION_BUSY`, and drains in-flight transfers. If the bounded drain period (`finsim.simulation.quiesce-timeout`, default to be set at implementation) expires, it aborts without changing state.
- A PostgreSQL advisory transaction lock serializes lifecycle operations, and application startup, across instances sharing the database.
- Asynchronous work retains its originating `simulationRunId`. Late responses for an old run are ignored as stale.

### D4. Restore transaction and failure semantics

This is **not distributed atomicity**. The guarantees are narrower and explicit:

- A failure before the database commit leaves live in-memory state unchanged.
- Success is reported only after every participant has committed and the new run is active.
- A failure after the database commit is never reported as success. The simulation enters `FAILED_RESTORE`, mutating operations stay rejected, and a successful reset is the recovery path. A crash in that window is handled by the startup behavior in D1.

Restore sequence:

1. Acquire the exclusive lifecycle lock.
2. Quiesce and drain.
3. Validate the snapshot: existence, checksum, participant versions, `bootId` compatibility.
4. Prepare all participants without changing live state.
5. Execute one database transaction: create the new run (`RESTORE_PENDING`), write opening ledger entries, replace persisted fault rules, update the active-run pointer.
6. Commit prepared in-memory participants.
7. Mark the run `ACTIVE` in memory and persistence.
8. Release the lock and report success.

A preparation failure aborts all participants and leaves the database and live state unchanged. An unexpected post-commit failure enters `FAILED_RESTORE` and is exposed by the status endpoint.

### D5. Snapshot contents, compatibility and boot scope

Snapshots persist metadata and serializable participant state in a `simulation_snapshots` table:

- Snapshot ID, name, description and creation metadata, and the source `simulationRunId`.
- Participant IDs and state versions.
- Per-rule PRNG state keyed by fault ID, plus any participating scenario-level or ATM-simulator PRNG state.
- Fault rules and their remaining `times` counters (`remainingCount`).
- Ledger watermark and per-account **settled and reserved** balances.
- Virtual clock state and the application `bootId`.
- A content checksum.

**D5 clarification for review ([#321](https://github.com/mhnuk2007/finsim/issues/321)).** The original seed and draw count identify a position only for the evaluator's historical double-only stream. Bounded integer calls can consume a variable number of generator steps. Capture the exact Java cursor in version 2 of the evaluator state and [persisted payload](../database.md#simulation_snapshots). Accept untagged seed/count pairs only under schema 1 and interpret each draw as a double. Reject ambiguous shapes or unsupported versions before mutating live state. This preserves the existing seed sequences and boot boundary.

**Virtual clock limitation.** Scheduled callbacks are in-memory `Runnable` instances and cannot be serialized safely. Clock snapshots are therefore restorable only within the same application boot. Restoring a snapshot from a previous boot fails with `SNAPSHOT_INCOMPATIBLE`. FinSim must not silently restore a partial clock. The limitation must be stated in the API documentation, user documentation and Cockpit wherever snapshots are created or restored. Rehydratable, data-described scheduled events may be proposed in a future ADR.

### D6. Baseline fixture

Reset restores a configured baseline fixture, defined with the existing `finsim/scenario/v1` participant, account, start-time and seed conventions, referenced by `finsim.simulation.baseline`. The default virtual start time is `Instant.EPOCH` unless configured. Reset creates a new run initialized from the fixture and never rewrites earlier runs.

### D7. HTTP API, guard and contract changes

| Method | Endpoint | Purpose |
| --- | --- | --- |
| `POST` | `/api/v1/simulations/snapshots` | Capture a snapshot (`201`) |
| `POST` | `/api/v1/simulations/reset` | New run from the baseline fixture (`200`) |
| `POST` | `/api/v1/simulations/snapshots/{snapshotId}/restore` | Restore a snapshot into a new run (`200`) |
| `GET` | `/api/v1/simulations/status` | Active run and lifecycle status (`200`) |

Restore creates a new run and never rewinds or deletes the source run. `durationMs` is measured and diagnostic, not a guarantee. The status endpoint distinguishes a healthy active run from `FAILED_RESTORE` and exposes `controlEnabled`.

All mutating endpoints use the guard from ADR 0003, `finsim.simulation.control-enabled` (`false` by default in `application-prod.yml`), returning `403 SIMULATION_CONTROL_DISABLED` when disabled.

| Error code | HTTP | Meaning |
| --- | --- | --- |
| `SIMULATION_CONTROL_DISABLED` | `403` | Simulation mutation is disabled (defined in ADR 0003) |
| `SIMULATION_BUSY` | `409` | Cannot enter a lifecycle operation |
| `SNAPSHOT_NOT_FOUND` | `404` | Unknown snapshot ID |
| `SNAPSHOT_INCOMPATIBLE` | `422` | Snapshot cannot be restored in this environment (for example a different boot) |
| `SNAPSHOT_INTEGRITY_FAILED` | `422` | Checksum or integrity validation failed |
| `SIMULATION_RESTORE_FAILED` | `500` | Failure after the execution phase began |
| `INTERNAL_ERROR` | `500` | Unexpected failure before the commit. The active run is unchanged and no reset is needed |

**Contract changes.** `contract/finsim-v1.openapi.yaml` gains the four endpoints above, the new error codes and their `Error.code` examples. `ApiErrorCode`, the HTTP exception mappings, OpenAPI and `ErrorCodeContractTest` must stay aligned. The participant `/finsim/v1/*` contract is unchanged. Update `docs/api-catalogue.md` if `#174` has merged (otherwise include these routes in `#174`).

### D8. External participant banks

The initial scope is FinSim-owned state. Sample banks hold their own in-memory balances, and the sample ATM (`atm-01`) holds in-memory cassette inventory and dispense state. FinSim cannot reset either without an explicit capability. Bank or ATM reset would require a capability declaration, a defined contract and operation, OpenAPI and Spectral validation, and a separate ADR or reviewed extension of this one. Until then, scenarios needing clean participants use fresh sandbox instances where possible, and the limitation is documented. FinSim will not claim atomic restore across independently deployed services.

### Open questions before acceptance

1. Should run-scoping changes ship inside `#28`'s ledger work or as a separate migration? Also settle `NUMERIC(19,4)` (as drafted in `#28`) versus `NUMERIC(22,8)` (already used in Flyway `V3` and `V8` and tested by `#26`) and the next real Flyway version number (`V8` is already used on `main`).
2. Is boot-scoped snapshot compatibility acceptable for the first release, given the documented limitation?
3. What retention policy applies to old runs, snapshots and traces?
4. Does participant-port ownership preserve ArchUnit and Spring Modulith boundaries—in particular, `finsim-core` or `finsim-api` services implementing a port owned by `finsim-sim`?
5. Should registry data (institutions, networks, memberships) stay outside run scope as proposed in D1, or should the baseline fixture be able to reset it?

Two earlier questions are decided above: lifecycle status is persisted for diagnostics (D1), and baseline initialization failure fails startup (D1).

## Alternatives considered

| Option | Why not |
| --- | --- |
| Truncate or delete ledger records on restore | Violates append-only history and destroys auditability. |
| Compensating reversals to rewind state | Cost grows with history, adds financial events that never happened, and replays still collide on IDs. |
| Separate database schema per run | Adds schema lifecycle, DDL cost and migration complexity; likely misses the performance target. |
| Event-sourced lineage as the whole mechanism | Does not by itself restore in-memory clock, PRNG and fault state, and complicates every balance read. Revisit if opening-entry cost proves too high. |
| Transaction rollback for the whole simulation | Cannot roll back in-memory state or external participants, and cannot serve the REST API. |
| JVM-wide lock only | Does not cover async transfers, timers or a second instance. |
| Serialize scheduled `Runnable` callbacks | Not a safe, portable snapshot format. |
| Restore by flipping only the active-run pointer | Does not restore virtual time, fault counters or PRNG position. |
| Pass `snapshotId` as a query parameter (`POST .../restore?snapshotId={id}`) | Path parameters (`.../snapshots/{snapshotId}/restore`) match existing routes (`/api/v1/transfers/{transactionId}/resolve`) and avoid putting resource identifiers in query strings on mutating `POST` requests. |

## Consequences

- **Easier:** Immutable, auditable history. Several runs coexist in one database. Deterministic scenario IDs are reusable. Scenarios reset and replay without a restart. Live `--verify-replay` and the Cockpit Scenario Runner (`#201`) become possible. New participants (such as `#204` holds) are additive.
- **Harder or riskier:** Ledger queries and projections become run-aware. Snapshot versioning must be maintained. Restore coordinates several modules, and PostgreSQL plus in-memory state cannot commit as one unit, so `FAILED_RESTORE` needs a documented recovery procedure. Clock snapshots are boot-scoped. External banks and `atm-01` are outside the boundary. Old runs and snapshots need a retention policy. Single-deployment scope is assumed.
- **Migrations and documentation:** Add `simulation_run_id` to run-scoped records. Add `simulation_state` and `simulation_snapshots`. Update uniqueness constraints, indexes and current-state queries. Coordinate ledger migrations with `#28` and use the next real Flyway version (`V8` is already used by `#33`, so verify the latest on `main`). Existing V8 `atm_withdrawals` and adjustment keys need `simulation_run_id` scoping too. Update OpenAPI, `ApiErrorCode`, and the API catalogue (`#174`). Document boot-scoped snapshots, the external participant limitation and failure recovery. Benchmark reset and restore.
- **Locked rules touched:** Preserves the locked rules in `docs/roadmap.md` §7—*FinSim never mutates an external institution's data*, *Every financial mutation is idempotent*, *`UNKNOWN` outcomes are resolved before any retry*, *Every posted journal balances*, *Finality is monotonic and append-only*, *Conservation invariants hold (netting sums to zero, `available + reserved = total`)*, *Everything simulated is labeled `SYNTHETIC`*, and *Decision algorithms are deterministic under a scenario seed*—along with Roadmap Correction 5 (*Two clocks*), Spring Modulith / ArchUnit encapsulation, guarded mutation (`finsim.simulation.control-enabled`), and honest boundaries.

## Verification

- **Unit tests:** Snapshot capture includes every participant. Participant versions are checked. A preparation failure aborts without changing live state. In-memory commits happen only after the database commit. Abort is exercised. Old-run responses cannot mutate the active run. Lock order is respected. A mismatched `bootId` is rejected. Per-rule PRNG sequences reproduce after mixed calls and repeated snapshots. Legacy seed/count fixtures reproduce double-only streams. Fault counters restore correctly.
- **Failure injection:** Failure at validation, at preparation, in the database transaction (the new run and pointer roll back), and after the database commit (`FAILED_RESTORE`, mutations rejected, recovery by reset). Startup with a stale active run, with an interrupted restore, and with baseline initialization failing.
- **Integration (PostgreSQL via Testcontainers):** Run-scoped uniqueness, append-only history across reset and restore, balanced opening entries per currency, pointer update atomic with run creation, current-state queries scoped to the active run, historical records reachable by run ID, serialized concurrent lifecycle operations, advisory locking, the `control-enabled` guard and error mappings, and OpenAPI plus `ErrorCodeContractTest` consistency.
- **Scenario and property tests:** At least 50 randomized scenarios in one Testcontainers lifecycle with no state leakage. Equivalent seeds and restored states give equal results. Balance invariants hold for every run. Restore never modifies historical ledger rows. Repeated reset and restore produce no identifier collisions.
- **Performance:** Measure snapshot, reset and restore at 100, 500 and 1,000 accounts, documenting hardware and PostgreSQL configuration (`shared_buffers`, `synchronous_commit`). Report p50 and p95 and compare with application restart and migration-based initialization. The sub-50ms figure is an objective to evaluate, not a correctness requirement.
- **Architecture:** `ModularityTests` and `ArchitectureRulesTests` pass. `finsim-sim` has no Spring or JPA dependency. `finsim-api` owns transactions and persistence. Verify `#173`'s `DiscreteVirtualClock.restore()` ownership-check and post-snapshot-cancellation fixes (assigned in ADR 0003 §4) are in place before clock participation.

**Implementation sequence** (independently reviewable, linked to this ADR once accepted):

1. Coordinator foundation: participant contract, run manager, lifecycle lock, quiescence, fake-participant tests (may be prototyped locally, merges only after ADR acceptance).
2. Clock (confirming `#173`'s `restore()` fix), `DeterministicRandom` / `FaultEvaluator` PRNG and fault-rule participants.
3. API and persistence adapter: snapshot storage, endpoints, `control-enabled` guard, errors, status.
4. Run-scoped ledger, coordinated with `#28`.
5. Verification, benchmark and documentation.
