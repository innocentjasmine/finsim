# Authorization capture under pool pressure

[Issue #325](https://github.com/mhnuk2007/finsim/issues/325) investigates whether the [capture worker](authorizations.md) keeps a database connection while waiting for a bank. The [#324 baseline](https://github.com/mhnuk2007/finsim/pull/440) measured 894 ms p95 cumulative pool wait for independent transfers with 32 workers and eight connections. The following smaller experiment isolates the participant call.

## Reproduce

Use JDK 21 and Docker for a disposable PostgreSQL 17 Testcontainer. From the repository root run

```bash
FINSIM_CAPTURE_LOAD=true ./gradlew :finsim-api:test --tests '*CapturePoolIntegrationTests' --rerun-tasks --info
```

For the baseline, copy only `finsim-api/src/test/java/io/github/mhnuk2007/finsim/CapturePoolIntegrationTests.java` to the same path in a separate checkout of `c46f132` and run the same command. Compare the `capture-pool` lines with `n=108`. The six-capture lines are warmups. The test is opt-in. Normal CI runs the ownership, interruption and virtual-expiry scenarios in `AuthorizationLifecycleIntegrationTests` without timing thresholds.

Each mode uses a fresh simulation run after two warmup batches. Each of 36 measured batches starts three USD 0.01 partial captures on separate USD 0.02 authorizations. When all three debits have reached the bank double, a same-key retry and four independent transfers start. The accounts and amounts follow #324 (ACC-1 to ACC-2 for captures, ACC-3 to ACC-4 for controls). DELAY waits 150 ms at debit. LOST_REPLY also returns a credit timeout after simulated application. Resolution confirms both legs. Each batch checks the replay, one journal entry per capture, and voids the remaining holds. Each run ends with a balance audit.

## Observations

Both revisions used Java 21, a 512 MiB G1 heap, four visible processors, tier 1 compilation, Spring Boot 4.2.1 and disposable local PostgreSQL 17.12. The local JUnit runs supplied database connection details directly because Docker was unavailable.

| Mode | Revision | Peak active / pending | Peak lock waiters | Oldest observed wait (ms) | Hold p95 (ms) | Capture p95 (ms) | Independent p95 (ms) |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Prompt | Baseline | 4 / 4 | 3 | 900.82 | 1235 | 1469.58 | 2890.93 |
| Prompt | Short transactions | 4 / 4 | 2 | 44.91 | 102 | 417.05 | 355.64 |
| Delay | Baseline | 4 / 4 | 3 | 650.48 | 838 | 1035.52 | 1323.03 |
| Delay | Short transactions | 4 / 5 | 3 | 132.06 | 182 | 917.24 | 691.55 |
| Lost reply | Baseline | 4 / 5 | 3 | 980.22 | 1718 | 2116.69 | 5395.98 |
| Lost reply | Short transactions | 4 / 4 | 3 | 25.99 | 74 | 637.48 | 401.72 |

- Hold measures the longest single Hikari lease per initiating capture. Nearest-rank p95 covers 108 captures and 144 independent transfers per mode. Service latency ends at the first response and excludes setup, replay and explicit resolution.
- A separate observer samples Hikari and ungranted PostgreSQL locks throughout the run, sleeping 5 ms between polls. Peaks can miss brief waits. The lock age is the maximum sampled age across the isolated database.
- In each mode, the debit double observed an active Spring transaction in 108 of 108 baseline calls and zero of 108 calls after the change. All four connections still saw simultaneous use. Peak pending even increased by one in the delay case. Shared-host timing varied substantially, so use the transaction check as the regression signal and repeat timings on a quiet host before estimating capacity.

## Cost at 32 workers

I also overlaid the production changes and migration on the #324 harness (`3848901`) and selected only its 32-worker CAPTURE and CAPTURE_DELAY cells. Both used eight connections, 32 warmup payments and three repetitions of 128 payments each. The mixed workload alternates full captures with a 20 ms debit delay and independent transfers. The harness checks participant effects, replays, ledger entries, balances and run isolation. All six repetitions finished with zero unresolved payments.

| Workload | Revision | Mean payments/s | Capture p95 (ms) | Cumulative capture hold p95 (ms) | Independent p95 (ms) | Independent pool wait p95 (ms) |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Capture | #324 published baseline | 76.5 | 863 | 158 | — | — |
| Capture | Short transactions | 30.4 | 4821 | 1262 | — | — |
| Mixed | #324 published baseline | 79.7 | 347 | 154 | 993 | 894 |
| Mixed | Short transactions | 65.8 | 1222 | 395 | 966 | 688 |

Here hold and wait sum all leases per payment. Full capture went from 3 to 22 explicit commits as the existing transfer and trace writes now commit separately. Under contention, these extra pool acquisitions can outweigh the time saved during I/O. The published baseline ran the entire matrix before reaching these cells. The shortened run had a different warmup history and ranged from 9 to 49 payments/s for capture and 43 to 94 for mixed traffic. These numbers do not establish a throughput gain. A follow-up could group adjacent trace writes within each local phase while preserving durable evidence before each remote call.
