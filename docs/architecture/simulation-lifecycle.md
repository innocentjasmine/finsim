# Simulation Lifecycle, Snapshot, Restore & Reset Architecture

> Implements **Issue [#32](https://github.com/mhnuk2007/finsim/issues/32)** and **Accepted [ADR 0005](../adr/0005-simulation-snapshot-reset-restore.md)**.

## 1. Architecture & Two-Phase Lifecycle Protocol

FinSim isolates mutable simulation runs without restarting JVMs or PostgreSQL containers by scoping financial records (`accounts`, `journal_entries`, `journal_postings`, `transfers`, `transfer_trace_events`, `atm_withdrawals`) by `simulation_run_id` while retaining append-only historical audit trails and registry configuration (`finsim-registry`) intact across resets.

- **Coordinator (`finsim-sim`):** `SimulationCoordinator` manages `SnapshotParticipant<S>` participants (`VirtualClockSnapshotParticipant`, `FaultEvaluatorSnapshotParticipant`) behind an exclusive/shared lifecycle gate:
  - Shared work permits (`WorkPermit` via `SimulationRunContext` in `finsim.transfer` & `VirtualClockService`, and `ObjectProvider<SimulationCoordinator>` in `FaultService`) hold the active `simulationRunId` across mutating transfers, ATM withdrawals, virtual clock advances, and fault rule mutations.
  - Exclusive lifecycle operations (`captureSnapshot`, `restore`, `reset`) reject incoming work immediately with `409 SIMULATION_BUSY`, wait up to `finsim.simulation.quiesce-timeout` (default `PT5S`) for active permits to drain, and acquire locks strictly in order `lifecycle gate -> participant / virtual-clock locks`.
  - A proven rollback leaves the previous lifecycle state intact. A failed recovery reset therefore keeps the mutation gate closed.
- **Durable activation ([#360](https://github.com/mhnuk2007/finsim/issues/360)).** Restore and reset commit the new rows and the `RESTORE_PENDING` pointer together. In `simulation_state`, `active_run_id` identifies the target and `source_run_id` identifies the live run at the start of the transition. The snapshot's original run can be different. The status API keeps the last active run ID until activation succeeds.
  - The coordinator keeps the exclusive drain while participants commit and restore extensions reconnect timers. After activation, a second transaction publishes `ACTIVE` only for the same boot and pending target. Both transactions take the lifecycle advisory lock independently.
  - If activation or publication fails, the coordinator attempts to mark that target `FAILED_RESTORE` before releasing the drain. A failed marker write leaves admission closed even when PostgreSQL still shows `RESTORE_PENDING`. A reset can retry recovery after the drain ends.
- **Startup and recovery.** Startup logs an interrupted transition and initializes a fresh baseline. Startup and recovery reset archive the superseded pending or failed row in `simulation_interrupted_runs` (V16) in the same transaction that replaces it. Archived `RESTORE_PENDING` means activation was never confirmed. For legacy rows the source can be unknown. Baseline initialization failure prevents readiness.

## 2. Known Boundaries & Failure Recovery (`FAILED_RESTORE`)

- **Boot-scoped virtual clock callbacks (`422 SNAPSHOT_INCOMPATIBLE`):** Because scheduled `VirtualClock` callbacks are in-memory `Runnable`s, full `VirtualClockSnapshot` objects are retained in memory keyed by `snapshotId` for the current JVM `bootId`, while `simulation_snapshots.payload_json` persists SHA-256 checksummed JSON metadata, ledger balances/holds, active `fault_rules`, and versioned per-rule PRNG cursors. Restoring a snapshot captured in an earlier JVM boot is rejected cleanly with `422 SNAPSHOT_INCOMPATIBLE`.
- **External institution state:** FinSim never mutates external participant banks or ATMs directly (`samples/bank-*`, `samples/atm-java`). External sample containers preserve their own in-memory balances/cassettes unless restarted independently.
- **Recovering from `FAILED_RESTORE`:** Read-only endpoints (`GET /api/v1/simulations/status`, `GET /api/v1/clock`, `GET /api/v1/transfers/*`) remain available for diagnostics while mutating endpoints return `500 SIMULATION_RESTORE_FAILED`. Run `POST /api/v1/simulations/reset` to clear ephemeral state and start a fresh `ACTIVE` baseline run.

### Fault generator replay

The API captures active rules in [evaluation order](../contract-v1.md#overlapping-fault-rules). The position in the checksummed `faultRules` array is the saved rank. Restore replaces all rules and assigns ranks in array order, independent of insertion order and restore timestamps. Legacy snapshots use the array order actually saved, since earlier registration order cannot be inferred. The same-boot requirement still applies. New registrations follow all restored rules.

For a newly registered probabilistic rule with no explicit seed, Java initializes its random stream without consuming a draw. Even a snapshot taken before the first eligible call therefore preserves the starting state. Independent registrations need an explicit seed to reproduce the same stream.

The Java engine preserves `java.util.Random` sequences for the same seed and ordered calls, including integer bounds. A double takes two generator steps. A bounded integer can take one or more because rejected samples consume steps too. [Snapshot schema 2](../database.md#simulation_snapshots) stores the exact cursor, so restoring each rule takes constant time regardless of the number of previous draws.

Schema 1 only recorded the seed and count. The evaluator used doubles, so the reader advances the generator by that many double draws using repeated squaring in logarithmic time. A legacy pair cannot reconstruct a mixed history. A subsequent capture writes schema 2. For seed `42`, the next double after `nextInt(10)` is `0.05466526274716077`. After one double it is `0.6832234717598454`.

Reproducibility is per engine. Browser Demo Mode uses an independent 32-bit generator. Compare intended financial effects across Java and Demo Mode, without requiring equal random samples.

## 3. Verified Latency Benchmark (`SimulationBenchmarkIntegrationTests`)

For the matched four-way comparison with 100 measurements per operation, see [Opening journal benchmarks](lifecycle-load.md). The original and preliminary measurements below used ten samples each.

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
> - **Preliminary 10-iteration experiment — 50-account opening batching ([`#323`](https://github.com/mhnuk2007/finsim/issues/323)):** Partitioning `100–1,000` accounts in `SimulationLifecycleService.postConfiguredBaselineBalances` / `restoreLedgerBalances` into independently balanced 50-account `OPENING` batches (measured in a standalone run on Windows 11, Java 21.0.11, PostgreSQL 17.11, `shared_buffers=128MB`, `synchronous_commit=on`, 2 warmup / 10 measured iterations; the baseline table above was not rerun in the same session, and the [follow-up](lifecycle-load.md) measures a reconstruction alongside the other variants) showed **higher observed median latency with mixed tail-latency results** versus the recorded single-entry baseline:
>   - `100` accounts: restore `251.50` ms p50 / `269.79` ms p95; reset `242.08` ms p50 / `265.64` ms p95 *(reset p95 improved vs `340.56` ms)*.
>   - `500` accounts: restore `1203.73` ms p50 / `1286.07` ms p95; reset `1220.74` ms p50 / `1329.47` ms p95 *(reset p95 improved vs `1358.58` ms)*.
>   - `1,000` accounts: restore `2413.74` ms p50 / `3340.23` ms p95; reset `2478.89` ms p50 / `3942.84` ms p95 (`capture`: `17.47` ms p50 / `83.40` ms p95).
>   - At `2` accounts (single batch), timings stayed comparable (`29.88` ms p50 restore, `27.26` ms p50 reset). Likely contributors include extra `postEntryInTx` round-trips, repeated `FIXTURE_EQUITY` row locks, and per-batch header inserts outweighing the smaller per-entry trigger scan (not independently profiled). Because the experimental batching patch was reverted without an immutable commit, these measurements cannot currently be independently reproduced; to reconstruct it, set `OPENING_BATCH_SIZE = 50` and partition `allocations` / non-zero `accounts` into 50-account chunks each balanced against `FIXTURE_EQUITY` with deterministic `-batch-000`..`-batch-NNN` keys inside the same activation transaction.
> - With ten measured iterations, nearest-rank p95 selects the slowest observation. Compare the results only under similar conditions. These timings measure lifecycle operations, not payment throughput.
> - **PostgreSQL trigger timing constraint:** Per the [PostgreSQL 17 `CREATE TRIGGER` documentation](https://www.postgresql.org/docs/17/sql-createtrigger.html), `DEFERRABLE` `CONSTRAINT TRIGGER`s are restricted to `AFTER ... FOR EACH ROW`. A plain statement-level `REFERENCING NEW TABLE` trigger executes per statement rather than at transaction commit and would reject valid entries that balance only on the final statement. Any future optimization must preserve commit-time validation across statements.
> - **Reproduce locally:** `.\gradlew.bat :finsim-api:test --tests "*SimulationBenchmarkIntegrationTests" --rerun-tasks` (output recorded in `finsim-api/build/test-results/test/TEST-io.github.mhnuk2007.finsim.SimulationBenchmarkIntegrationTests.xml`).
