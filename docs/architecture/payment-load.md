# Local payment load test

Use this [#324](https://github.com/mhnuk2007/finsim/issues/324) benchmark to compare transfer, recovery and card settlement changes on the same machine. It exercises the Spring services, fault evaluator, traces, Hibernate, Flyway schema and PostgreSQL. A local participant double records calls and deduplicates deliveries. The results exclude HTTP transport and external bank processing.

## Reproduce

Use Bash, Git, JDK 21, Python 3.10+ and PostgreSQL 17 server tools with the `pg_stat_statements` extension (often packaged as contrib). Run as an unprivileged user with space for a temporary cluster. Set `PG_BIN` to the directory containing `initdb`, `pg_ctl` and `postgres` if `pg_config --bindir` points elsewhere. From the repository root, choose one profile.

```bash
bash scripts/payment-load.sh smoke      # 1 × 32 per cell, correctness only
bash scripts/payment-load.sh baseline   # 3 × 128 per cell, initial comparison
bash scripts/payment-load.sh full       # 3 × 1024 per cell, use for tail investigation
```

The script initializes a new cluster under `TMPDIR`, binds it to IPv4 loopback on a random port with a random password and stops it on exit. It accepts no target URL. Spring starts on loopback with a test-only connection pool and in-process banks. No running FinSim instance, public sandbox, Docker or sample bank processes are needed. The Gradle task is opt-in and outside `build` and `test`.

Under `finsim-api/build/payment-load/<profile>/`, each invocation replaces the previous output for that profile.

- `environment.json` records the checkout revision, platform, Java, PostgreSQL, seed, sample plan and resource settings.
- `samples.jsonl` contains one row per verified repetition with individual service and connection timings in nanoseconds. Failed or interrupted runs may leave a partial file.
- `summary.json` contains pooled nearest-rank percentiles, run-to-run variation and resource usage. Regenerate it with `python3 scripts/payment-load-report.py finsim-api/build/payment-load/baseline`. The reporter rejects missing cells, iterations and database measurements.

## Fixed workload

Each of the six rows runs at 1, 8 and 32 workers. Each cell starts with 32 untimed warmup payments. Each warmup and measured repetition gets a fresh simulation run, initial balances, rules and empty banks. Old runs remain in the same cluster to exercise run isolation. The key sequence repeats across runs. Seed 324 and probability 1 make fault selection deterministic. IDs and scheduling vary.

Every payment moves USD 0.01 from bank-a ACC-1 (USD 1,000) to bank-b ACC-2 (USD 250). Mixed rows alternate this flow with independent ordinary transfers from bank-b ACC-3 to bank-a ACC-4 with the same opening balances. Only the primary flow hits the bank-a debit rule. With one worker the flows alternate serially.

| Workload | Primary operation | Independent transfers |
| --- | --- | --- |
| HEALTHY | One ordinary transfer | None |
| DELAY | Inject 20 ms before the debit | Half |
| DUPLICATE | Deliver the same debit key twice | None |
| RECOVERY | Drop the reply after applying the debit, require UNKNOWN, query status and resolve to COMPLETED | None |
| CAPTURE | Capture a previously authorized amount in full | None |
| CAPTURE_DELAY | Capture with a 20 ms debit delay | Half |

A fixed executor releases the first workers together. Each takes another queued order when free. Throughput includes all payments from release through the last completion. Individual latency starts when a worker picks up the order. Recovery includes resolution. Authorization setup, same-key replay and post-run audits are outside the timed window.

## Reading the results

- The JVM uses G1, a fixed 512 MiB heap, four visible processors and tier 1 compilation. Hikari has eight connections. PostgreSQL uses 128 MiB shared buffers, 24 maximum connections and default durability settings. Keep hardware, temporary storage, workload order, software and background activity comparable. The JVM processor setting influences scheduling. Host CPU capacity can still vary.
- `paymentsPerSecond` and `primaryP95MsAcrossRuns` report the mean and sample standard deviation of the per-run values. The other percentiles pool observations across runs. Mixed workloads report primary and control latencies separately. The full profile yields 3,072 observations per cell or 1,536 per flow in mixed cells. Use it for p99 comparisons. With 192 observations in a mixed baseline flow, p99 is the second slowest observation.
- `primaryLessConfiguredDelayMs` subtracts the requested 20 ms from each affected sample. Scheduler oversleep, orchestration and database work remain. Control observations have no subtraction. A lease can span the injected sleep. Avoid adding connection hold time to latency.
- `waitMs` times each call to Hikari for a connection. `holdMs` spans acquisition through return. Per-payment values sum leases, with primary and control wait distributions separated. PostgreSQL execution time comes from top-level `pg_stat_statements` after resetting counters at the start of the timed interval. SQL counts exclude transaction control and statistics queries. Commits count successful explicit JDBC commits in worker transactions. These are distinct from implicit autocommit statements. Database execution includes lock waits and test guard overhead.
- `heapMiB` lists used heap before and after each timed run without forcing GC. `peakUnresolved` counts overlapping observed UNKNOWN intervals. `maxObservedUnknownMs` measures the longest interval from an UNKNOWN reply through resolution. `endUnresolved` and `oldestEndMs` report the largest final backlog and oldest creation age across repetitions, including IN_PROGRESS.

## Correctness and CI

The smoke profile can gate correctness on a runner with the prerequisites. Each request must finish with its own persisted COMPLETED transfer. Replaying the same key must return the same identity. Banks must see exactly the expected delivery counts and a single debit and credit effect. Every currency journal must balance. Recovery posts two entries through clearing, normal settlement and capture one each. Checks cover the individual postings, fixture balances, cleared holds, captured amounts, final authorization states and ledger audit. Test-only triggers reject writes to a different run on the account, journal, transfer, trace and authorization tables while the fixture is active.

Keep throughput, percentiles, database timings, heap changes and the transient recovery peak informational. CI scheduling, shared storage and GC affect them. Compare the same profile before and after a change, including the [#325 capture investigation](https://github.com/mhnuk2007/finsim/issues/325).

## Initial baseline

The [machine-readable results](payment-load-baseline.json) cover Spring Boot 4.2.1 on upstream `c46f132`, Java 21.0.13.1 and PostgreSQL 17.12. The Linux x86-64 workspace used temporary memory-backed storage. The baseline profile completed 54 measured repetitions, 6,912 distinct payments, 1,152 lost-response recoveries and 127,872 connection leases. Every repetition ended with zero unresolved payments. The 576 warmup payments are excluded.

| Workload at 32 workers | Payments/s, mean ± SD | Primary p95 (ms) | Control p95 (ms) |
| --- | ---: | ---: | ---: |
| Healthy | 24.6 ± 3.7 | 2,105 | — |
| Transfer delay | 48.7 ± 30.5 | 2,208 | 1,964 |
| Duplicate debit delivery | 65.3 ± 5.2 | 769 | — |
| Lost debit reply and resolution | 30.8 ± 20.6 | 11,427 | — |
| Capture | 76.5 ± 3.9 | 863 | — |
| Capture delay | 79.7 ± 1.1 | 347 | 993 |

The shared host showed substantial variation. For example, the eight-worker transfer-delay repetitions ranged from 3.9 to 118.4 payments/s. All repetitions were retained. Avoid ranking workloads by these timings. The 32-worker mixed capture run showed a p95 cumulative pool wait of 894 ms for independent transfers. Repeat on a quiet host with the full profile and a matching traffic mix before attributing that wait to a particular transaction boundary.
