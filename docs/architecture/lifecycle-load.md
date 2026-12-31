# Opening journal benchmarks for reset and restore

**Keep the single opening in production for now.** At 1,000 accounts, groups of 250 improved both median and p95 latency for reset and restore. At 500 accounts the same grouping raised p95 on both paths. The results support testing a size threshold on persistent storage before changing visible journal cardinality. This completes the matched experiment requested in [#323](https://github.com/mhnuk2007/finsim/issues/323).

## Results

Times are **p50 / p95 in milliseconds**. Each pair represents 100 measured operations. Single is the existing one-entry algorithm. A group limit greater than or equal to the account count also writes one entry, so differences between those cases illustrate run variability.

| Accounts | Group limit | Reset | Capture | Restore |
| ---: | ---: | ---: | ---: | ---: |
| 2 | Single | 13.11 / 31.06 | 6.54 / 13.29 | 14.64 / 24.31 |
| 2 | 50 | 13.18 / 27.85 | 6.66 / 14.10 | 14.30 / 29.81 |
| 2 | 100 | 13.22 / 23.18 | 5.95 / 13.93 | 14.89 / 35.02 |
| 2 | 250 | 12.41 / 27.95 | 6.03 / 15.35 | 14.60 / 31.62 |
| 100 | Single | 81.57 / 159.93 | 9.29 / 23.00 | 80.79 / 131.28 |
| 100 | 50 | 84.22 / 156.94 | 9.09 / 23.47 | 91.03 / 160.25 |
| 100 | 100 | 78.25 / 140.78 | 8.78 / 18.86 | 83.67 / 124.78 |
| 100 | 250 | 81.35 / 145.69 | 9.60 / 23.42 | 77.47 / 146.72 |
| 500 | Single | 426.41 / 646.77 | 21.47 / 45.37 | 428.65 / 673.37 |
| 500 | 50 | 435.85 / 725.83 | 20.80 / 42.45 | 443.83 / 839.00 |
| 500 | 100 | 392.02 / 682.87 | 20.20 / 47.86 | 399.69 / 659.43 |
| 500 | 250 | 404.02 / 712.62 | 20.70 / 55.45 | 399.34 / 801.07 |
| 1,000 | Single | 946.63 / 1,183.94 | 32.27 / 48.12 | 950.03 / 1,246.63 |
| 1,000 | 50 | 897.44 / 1,235.29 | 30.72 / 58.50 | 879.88 / 1,329.18 |
| 1,000 | 100 | 759.00 / 1,118.70 | 30.36 / 63.64 | 751.25 / 1,090.86 |
| 1,000 | 250 | 728.61 / 1,032.68 | 33.05 / 55.67 | 709.02 / 1,022.32 |

The [48-row summary](lifecycle-load-baseline.csv) includes sample counts, latency percentiles and mean SQL calls, JDBC commit times and V9 trigger times for every operation. Batch zero denotes the single entry.

- **2 accounts.** Baseline p95 was 31.06 ms for reset, 13.29 ms for capture and 24.31 ms for restore. Every variant met [ADR 0005’s sub-50 ms objective](../adr/0005-simulation-snapshot-reset-restore.md) at this size.
- **100 accounts.** Only the 50-account limit splits the entry. Both medians increased. Reset p95 decreased slightly while restore p95 increased.
- **500 accounts.** Groups of 100 lowered reset and restore medians by 8.1% and 6.8%. Reset p95 rose 5.6% while restore p95 fell 2.1%. Groups of 250 raised reset and restore p95 by 10.2% and 19.0%.
- **1,000 accounts.** Groups of 250 lowered reset and restore medians by 23.0% and 25.4%, and p95 by 12.8% and 18.0%. Groups of 100 also improved both measures. Groups of 50 improved medians while increasing both p95 values. Capture has no opening journal and showed no consistent benefit.

### Where the time went

At 1,000 accounts the following means include all 100 measured calls. Pairs are **reset / restore**.

| Group limit | SQL executions | JDBC commit (ms) | V9 validation (ms) |
| ---: | ---: | ---: | ---: |
| Single | 3,015 / 3,016 | 469.17 / 476.95 | 465.81 / 473.28 |
| 50 | 3,186 / 3,187 | 133.27 / 130.73 | 128.96 / 126.13 |
| 100 | 3,096 / 3,097 | 145.84 / 153.58 | 142.17 / 149.21 |
| 250 | 3,042 / 3,043 | 206.57 / 196.97 | 203.23 / 193.33 |

Smaller groups reduced the time V9 spent summing each entry per posting. The 50-account case had the lowest validation time and 171 additional SQL executions per transition. The 250-account case added only 27 executions and had the lowest end-to-end medians. Individual costs for repeated equity locks, header writes and ORM work were not isolated. PostgreSQL logged no lock waits reaching the 1 ms reporting threshold during this single-caller benchmark. Shorter waits remain possible.

This single run does not establish an optimal crossover point. A follow-up should repeat the 250-account candidate on persistent storage between 500 and 1,000 accounts and review consumers of opening history. The measured gain came with the existing triggers intact, so this experiment did not add a second design that deduplicates validation at commit.

## Reproduce

Use the [local PostgreSQL 17 prerequisites](payment-load.md#reproduce), with space for a disposable cluster. Run from the repository root as an unprivileged user. The integration tests use Docker. The load commands start and stop a local PostgreSQL instance on loopback and never take an existing database URL.

```bash
./gradlew :finsim-api:test --tests '*OpeningBatchesIntegrationTests' \
  --tests '*JournalCommitInvariantsIntegrationTests' --tests '*DoubleEntryLedgerIntegrationTests' \
  --tests '*SimulationLifecyclePersistenceIntegrationTests'
bash scripts/payment-load.sh smoke lifecycle       # 2 measured rounds, wiring check only
bash scripts/payment-load.sh baseline lifecycle    # 100 measured rounds, results below
bash scripts/payment-load.sh full lifecycle        # 200 measured rounds
```

Each invocation replaces the profile's files in `finsim-api/build/lifecycle-load/<profile>/`. Keep `environment.txt`, `samples.csv`, `lock-waits.log` and `summary.csv` together. The [reporter](../../scripts/lifecycle-report.py) rejects missing or duplicate samples and unexpected deferred check counts. To recalculate the summary, run `python3 scripts/lifecycle-report.py finsim-api/build/lifecycle-load/baseline`.

## What changed in the experiment

[LifecycleLoad](../../finsim-api/src/test/java/io/github/mhnuk2007/finsim/load/LifecycleLoad.java) constructs a lifecycle service using the real coordinator, repositories, activation protocol and snapshot extensions. The [test ledger](../../finsim-api/src/test/java/io/github/mhnuk2007/finsim/load/OpeningBatches.java) intercepts the opening command after the normal reset or restore code has built it. A limit of zero passes that command straight to the existing posting path. All variants use this same test wiring. This reconstructs the idea in [#517](https://github.com/mhnuk2007/finsim/pull/517) without relying on its reverted patch or its historical timings.

For a split opening, take consecutive non-equity lines in their original order and recalculate `FIXTURE_EQUITY` separately for every currency in each group. A net credit gets a debit offset, a net debit gets a credit offset, and a zero net needs none. Both the transaction ID and idempotency key receive deterministic `-batch-000`, `-batch-001`, … suffixes. A single group retains the original identifiers. Holds are restored after posting. All groups and the pending run pointer share the first activation transaction. The separate publication step remains unchanged.

For these single-currency fixtures each nonempty group adds one header and one equity posting. At 1,000 accounts the single opening has 1,001 lines. Groups of 50, 100 and 250 produce 20, 10 and 4 entries with 51, 101 and 251 lines each, respectively. The last group may be shorter for other sizes. The experiment never changes the production journal shape.

## Measurement protocol

- **Host and database.** Linux x86-64 on an AMD EPYC 7763 host, OpenJDK 21.0.13.1, G1, 512 MiB fixed heap, four JVM processors, tiered compilation capped at level 1. Spring Boot 4.2.1 and PostgreSQL 17.12 on a memory-backed temporary filesystem with `shared_buffers=128MB`, `synchronous_commit=on`, `fsync=on`, `track_functions=pl` and `pg_stat_statements`. All variants used the same checkout of [3a51027](https://github.com/mhnuk2007/finsim/commit/3a510279ecbd4a31dd61f6457994e63da18d53ea) plus the [test harness](https://github.com/innocentjasmine/finsim/commit/2c579af0775861057c30b40460bd4384a8fdbe75). The published branch subsequently picked up the roadmap-only update in [#537](https://github.com/mhnuk2007/finsim/pull/537). The measured run launched the Java entry point directly on Gradle’s test runtime classpath with the same JVM settings. The wrapper also passed the smoke profile. Storage latency on a persistent volume may differ.
- **Workload.** One JVM and one migrated cluster, eight-connection pool, one caller. Fixtures increase from 2 to 1,000 accounts, alternating banks A and B with USD 100 each. Each variant first resets and captures its own fixed snapshot. Each round resets, captures the current state and restores that fixed snapshot. The first variant rotates every round. Historical rows accumulate, so comparisons within a size are more informative than comparisons across sizes.
- **Timing.** Two warmup rounds per size and variant, then 100 measured rounds. Each of 16 cells has 100 resets, 100 captures and 100 restores, giving 4,800 measured service calls. Elapsed time includes transaction completion. Nearest-rank p50 and p95 use sorted samples 50 and 95. JVM startup, provisioning, probes and audit assertions are outside the timers. These are local measurements on shared infrastructure with instrumentation enabled. Other verification jobs overlapped part of the run. The Windows ten-sample results in the [lifecycle note](simulation-lifecycle.md) are historical context only.
- **Attribution.** SQL calls count top-level executions from `pg_stat_statements` per operation, excluding transaction boundaries and the stats probes. JDBC commit time sums the caller's successful `Connection.commit()` calls, including deferred checks. V9 time is the change in `pg_stat_user_functions.total_time` for `enforce_balanced_journal_entry` after requesting a stats flush. It overlaps commit time. One V9 call is required per posting, including equity. Capture has no postings. Lock monitoring uses `log_lock_waits=on` and a 1 ms `deadlock_timeout` for this profile only.

## Correctness checks

- The runner reconciles the materialized balances to the journal and checks the exact fixture amounts, equity, entry counts and posting counts on the first and last measured reset and restore for each variant.
- [OpeningBatchesIntegrationTests](../../finsim-api/src/test/java/io/github/mhnuk2007/finsim/load/OpeningBatchesIntegrationTests.java) uses groups of two to force a short final group. Two restores of the same snapshot must preserve the original run, a negative settled balance, a hold and exact USD and EUR equity. Each set of three opening entries must have distinct expected keys and one creating transaction ID.
- An overlong account reference in the last group must roll back earlier groups and leave both run pointers unchanged. Two writers contend on shared accounts, with blocking confirmed via `pg_blocking_pids`. A separate scenario checks that reset drains an admitted writer and rejects new work until publication.
- [JournalCommitInvariantsIntegrationTests](../../finsim-api/src/test/java/io/github/mhnuk2007/finsim/JournalCommitInvariantsIntegrationTests.java) exercises SQL directly. A one-unit discrepancy in the eighth decimal place can be corrected by the last statement. Equal and opposite USD and EUR deltas still fail at commit and leave no journal rows. Existing tests cover V14's run and currency foreign keys, empty headers and sealed entries.

The [PostgreSQL 17 trigger rules](https://www.postgresql.org/docs/17/sql-createtrigger.html) restrict deferred constraint triggers to `AFTER ROW`. A statement-level check would fire too early for the last-statement scenario. The experiment retains V9 and V14 throughout. No migration or production behavior changes.
