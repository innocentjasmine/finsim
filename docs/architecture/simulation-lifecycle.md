# Simulation Lifecycle, Snapshot, Restore & Reset Architecture

> Implements **Issue [#32](https://github.com/mhnuk2007/finsim/issues/32)** and **Accepted [ADR 0005](../adr/0005-simulation-snapshot-reset-restore.md)**.

## 1. Architecture & Two-Phase Lifecycle Protocol

FinSim isolates mutable simulation runs without restarting JVMs or PostgreSQL containers by scoping financial records (`accounts`, `journal_entries`, `journal_postings`, `transfers`, `transfer_trace_events`, `atm_withdrawals`) by `simulation_run_id` while retaining append-only historical audit trails and registry configuration (`finsim-registry`) intact across resets.

- **Coordinator (`finsim-sim`):** `SimulationCoordinator` manages `SnapshotParticipant<S>` participants (`VirtualClockSnapshotParticipant`, `FaultEvaluatorSnapshotParticipant`) behind an exclusive/shared lifecycle gate:
  - Shared work permits (`WorkPermit` via `SimulationRunContext` in `finsim.transfer` & `VirtualClockService`, and `ObjectProvider<SimulationCoordinator>` in `FaultService`) hold the active `simulationRunId` across mutating transfers, ATM withdrawals, virtual clock advances, and fault rule mutations.
  - Exclusive lifecycle operations (`captureSnapshot`, `restore`, `reset`) reject incoming work immediately with `409 SIMULATION_BUSY`, wait up to `finsim.simulation.quiesce-timeout` (default `PT5S`) for active permits to drain, and acquire locks strictly in order `lifecycle gate -> participant / virtual-clock locks`.
  - Pre-DB failures abort prepared participant handles without mutating live memory or committed rows; post-commit participant activation failures mark both the coordinator and `simulation_state` (`V10`) as `FAILED_RESTORE`, returning `500 SIMULATION_RESTORE_FAILED` on mutating requests until `POST /api/v1/simulations/reset` recovers cleanly.
- **PostgreSQL Advisory Locking & Startup Recovery (`finsim-api`):** `SimulationAdvisoryLock` serializes startup baseline initialization and lifecycle transitions via `pg_advisory_xact_lock`. On startup, `SimulationStartupInitializer` logs and supersedes any stale `RESTORE_PENDING` or prior-boot state, opens configured `finsim.simulation.baseline-balances` against `FIXTURE_EQUITY`, and fails fast if baseline initialization fails.

## 2. Known Boundaries & Failure Recovery (`FAILED_RESTORE`)

- **Boot-scoped virtual clock callbacks (`422 SNAPSHOT_INCOMPATIBLE`):** Because scheduled `VirtualClock` callbacks are in-memory `Runnable`s, full `VirtualClockSnapshot` objects are retained in memory keyed by `snapshotId` for the current JVM `bootId`, while `simulation_snapshots.payload_json` persists SHA-256 checksummed JSON metadata, ledger balances/holds, active `fault_rules`, and per-rule `(seed, drawIndex)` PRNG cursors. Restoring a snapshot captured in an earlier JVM boot is rejected cleanly with `422 SNAPSHOT_INCOMPATIBLE`.
- **External institution state:** FinSim never mutates external participant banks or ATMs directly (`samples/bank-*`, `samples/atm-java`). External sample containers preserve their own in-memory balances/cassettes unless restarted independently.
- **Recovering from `FAILED_RESTORE`:** Read-only endpoints (`GET /api/v1/simulations/status`, `GET /api/v1/clock`, `GET /api/v1/transfers/*`) remain available for diagnostics while mutating endpoints return `500 SIMULATION_RESTORE_FAILED`. Run `POST /api/v1/simulations/reset` to clear ephemeral state and start a fresh `ACTIVE` baseline run.

## 3. Verified Latency Benchmark (`SimulationBenchmarkIntegrationTests`)

Measured with `SimulationBenchmarkIntegrationTests` against PostgreSQL 17 (`postgres:17-alpine` via Testcontainers, Spring Boot 4.2.0, `Hibernate` batch size `250`, batch `UNNEST` account provisioning in `LedgerService`):

- **Host environment:** Windows 11, Java `21.0.11` (`maxHeapMB=512`), `8` CPUs, Docker Desktop (`29.10.2`).
- **PostgreSQL configuration:** `PostgreSQL 17.11 (x86_64-pc-linux-musl)`, `shared_buffers=128MB`, `synchronous_commit=on`.
- **Cold baseline comparison:** `SimulationBenchmarkIntegrationTests` Spring Boot + Testcontainers context startup `41.69 s` (`508 ms` recorded Flyway `V1–V10` schema migration duration).

| Fixture Accounts | Capture `p50` (ms) | Capture `p95` (ms) | Restore `p50` (ms) | Restore `p95` (ms) | Reset `p50` (ms) | Reset `p95` (ms) |
|---:|---:|---:|---:|---:|---:|---:|
| `2` *(default sandbox)* | `16.26` | `20.90` | `36.14` | `40.58` | `31.12` | `36.47` |
| `100` | `65.41` | `70.97` | `220.70` | `247.96` | `224.26` | `340.56` |
| `500` | `65.50` | `80.16` | `862.92` | `1222.64` | `923.65` | `1358.58` |
| `1,000` | `78.37` | `86.81` | `2159.60` | `2533.45` | `2146.29` | `2600.45` |

> **Benchmark observations:**
> - On the representative `2`-account `sandbox` fixture (`bank-a:ACC-1`, `bank-b:ACC-2`), `capture` (`16.26 ms` p50), `restore` (`36.14 ms` p50 / `40.58 ms` p95), and `reset` (`31.12 ms` p50 / `36.47 ms` p95) all complete under ADR 0005's `< 50 ms` objective even with `synchronous_commit=on`—roughly **1,000× faster** than cold container + Spring restart (`41.69 s`) and **15× faster** than cold Flyway DDL (`508 ms`).
> - At `100–1,000` accounts inside a single `OPENING` journal entry, `V9`'s deferred `chk_journal_postings_balanced` constraint trigger fires `FOR EACH ROW` (`N + 1` PL/pgSQL sum scans per commit), producing the observed linear-to-quadratic scaling on `restore`/`reset` while `capture` remains `~65–87 ms` across all tested sizes. Switching `chk_journal_postings_balanced` to statement-level `REFERENCING NEW TABLE` validation in a future migration would eliminate trigger amplification on bulk multi-account fixtures without relaxing per-currency zero-sum guarantees.
> - **Reproduce locally:** `.\gradlew.bat :finsim-api:test --tests "*SimulationBenchmarkIntegrationTests" --rerun-tasks` (output recorded in `finsim-api/build/test-results/test/TEST-io.github.mhnuk2007.finsim.SimulationBenchmarkIntegrationTests.xml`).
