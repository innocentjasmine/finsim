# Fault-rule query and retry profile

This [#327](https://github.com/mhnuk2007/finsim/issues/327) experiment measures one outbound fault decision. It uses [#324's local load setup](payment-load.md) with a disposable PostgreSQL 17 cluster, Spring, Hibernate, the migrated schema, four worker threads, an eight-connection pool and the same 512 MiB Java 21 heap. No participant HTTP requests, transfer orchestration or injected delays enter the timings.

## Reproduce

Follow the [PostgreSQL prerequisites](payment-load.md#reproduce) and run from the root as an unprivileged user.

```bash
./gradlew :finsim-api:test --tests '*FaultRetryTest' --tests '*FaultServiceTest'
bash scripts/payment-load.sh smoke faults      # 1 × 32 calls per cell
bash scripts/payment-load.sh baseline faults   # 3 × 128
bash scripts/payment-load.sh full faults       # 3 × 1,024
```

The second argument selects the opt-in fault profile. Omitting it runs the original payment suite. Each run replaces the selected profile under `finsim-api/build/fault-load/<profile>/`. Check for a fresh `summary.json` before using the results. It records the revision, runtime, workload and per-repetition metrics. `samples.jsonl` contains the individual calls grouped by worker. `plans.txt` contains PostgreSQL `EXPLAIN (ANALYZE, BUFFERS)` output for both equivalent full-row selects on each fixture.

## What varies

Four banks each hold 0, 10 or 1,000 rows. The empty control has one cell per topology and query path. Nonempty histories are all active, 90% depleted, fully depleted, or all active with no matching stage. The fixture mixes wildcard and DEBIT rules, calls `debit_source` with uppercase bank names, and uses CREDIT for the no-match control. Active rules have unlimited counts, probability 0.25 and seed 42 plus their one-based position. Depleted rows have zero remaining uses.

Four workers start together and split calls equally, either against one shared target or one bank per worker. Each path gets 32 untimed calls per cell. The first path rotates across repetitions. Each batch resets the evaluator streams. Before recording results, the fixture checks fetched row counts, the unordered collection of winner IDs and every final PRNG state across paths. The order of worker completion can vary.

| Path | Database | Java |
| --- | --- | --- |
| `DEFENSIVE` | Production case-insensitive repository query, ordered by registration position then ID | Filter active, sort again, map and evaluate |
| `QUERY_ONLY` | Same repository query | Same pipeline without the second sort |
| `ACTIVE_SQL` | Test-only JPQL adds `remainingCount is null or remainingCount > 0` with the same target and order | Retain the defensive activity check, omit the sort |

Only the first two paths isolate sorting cost. The last path goes through a shared JPA entity manager instead of the Spring Data repository proxy. Compare it with `QUERY_ONLY` as an end-to-end candidate. All paths use the same transaction template and real synchronized evaluator. Timed calls use the test harness to vary ordering without modifying production code.

- Rows count hydrated entities per call. Bytes are mean worker-thread allocations from the JDK thread management bean, excluding PostgreSQL and other threads.
- Total latency spans transaction acquisition through completion. Monitor entry measures elapsed time to enter the evaluator's intrinsic lock, including clock overhead and possible descheduling. Evaluation times the reentrant call while holding that lock. Empty candidate lists bypass evaluation and record zero for both. Neither measure is a CPU-time counter.
- Each p95 is the nearest rank within one repetition. Reproduce on the same host before drawing conclusions about small deltas. There are no latency thresholds in CI.

## Sorting and synchronization safeguards

Keep the reversed-input regression in [FaultServiceTest](../../finsim-api/src/test/java/io/github/mhnuk2007/finsim/faults/FaultServiceTest.java). A query-only implementation relies on ordered input and cannot repair the intentionally reversed tied rows in that test. Before removing the sort, move the order guarantee to a tested repository boundary. Insert tied rows in reverse ID order and check both ordered reads against PostgreSQL, including snapshot restore. Keep a service-level guard that detects an out-of-order source or explicitly retain normalization. Sorting a snapshot and selecting a winner must agree.

## Retry and restore

[FaultRetryTest](../../finsim-api/src/test/java/io/github/mhnuk2007/finsim/faults/FaultRetryTest.java) fixes A at probability 0.70, seed 42, two uses and stage DEBIT. B and C are guaranteed one-use wildcard rules. The test interleaves a second outbound CREDIT call between selection and the conditional write using a repository double. It can consume B without visiting A's stream. The test repeats both paths after restoring the rules and evaluator snapshot.

| Outbound call and attempt | Selected | A draw index | A cursor | Remaining A/B/C after write |
| --- | --- | ---: | ---: | --- |
| Uncontended DEBIT, 1 | B | 1 | 15386904305625 | 2/0/1 |
| Contended DEBIT, 1 | B, conditional write loses | 1 | 15386904305625 | 2/0/1 |
| Interleaved CREDIT, 1 | B, consumes last use before DEBIT writes | 1 | 15386904305625 | 2/0/1 |
| Contended DEBIT, 2 | A | 2 | 13493716152507 | 1/0/1 |

A misses at 0.727564 and wins at 0.683223 on retry. Guaranteed B and C create no PRNG streams. A draw belongs to an evaluation attempt. Losing the conditional decrement consumes that draw even when the same outbound call retries. The original caller returns A instead of B, and C remains untouched. Preserving a finite budget alone cannot establish identical retry outcomes.

The PostgreSQL preflight separately forces equal registration positions and checks ascending ID order. It compares the production service before restore with each candidate after restoring active rules and a nonzero cursor. It checks six decisions, all remaining counts and the full stream map after each step. A separate concurrent service probe sends 48 calls to a seven-use rule and 16 to an unrelated bank. It requires exactly seven matching triggers, no unrelated hits, nonnegative observed counts and a final count of zero.

## Baseline and recommendation

**Keep the defensive sort and the evaluator lock. Review SQL filtering separately.** No production code, random draw policy or [#99 transaction boundary](https://github.com/mhnuk2007/finsim/issues/99) changed.

The [fixture at 65740a2](https://github.com/innocentjasmine/finsim/commit/65740a20ad4a44142e47895943072d298d01d013) ran on a shared Linux x86-64 host with temporary memory-backed storage, Java 21.0.13.1, Spring Boot 4.2.1 and PostgreSQL 17.12. The [per-repetition CSV](fault-load-baseline.csv) contains the `results` array of `summary.json` in run order. All 54 cells completed three repetitions of 128 measured calls, for 20,736 calls plus 1,728 warmups. All correctness probes passed. The [18 query plans](fault-load-plans.txt) cover both predicates for every history.

The table reports the median of three per-run p95s in milliseconds, with mean allocated bytes per call in parentheses (also the median across runs). Each bank has 1,000 rows. Shared means all four workers use the same bank. Independent means four distinct banks.

| History | Targets | Defensive | Query only | Active SQL |
| --- | --- | ---: | ---: | ---: |
| Active | Shared | 36.43 (2,656,472) | 42.34 (2,640,144) | 39.36 (2,639,400) |
| Active | Independent | 42.83 (2,661,202) | 35.57 (2,644,874) | 31.82 (2,644,130) |
| 90% depleted | Shared | 47.58 (2,604,646) | 56.26 (2,602,782) | 7.78 (294,198) |
| 90% depleted | Independent | 40.93 (2,605,141) | 43.79 (2,603,277) | 8.92 (294,693) |
| All depleted | Shared | 54.78 (2,598,217) | 46.98 (2,598,089) | 9.08 (29,777) |
| All depleted | Independent | 31.87 (2,598,217) | 35.46 (2,598,089) | 3.79 (29,777) |
| No matching stage | Shared | 40.74 (2,746,753) | 42.99 (2,730,425) | 38.36 (2,729,681) |
| No matching stage | Independent | 33.49 (2,746,753) | 51.39 (2,730,425) | 88.10 (2,729,681) |

**Ordering.** Removing the Java sort saved 16,328 bytes per call with 1,000 active rules (about 0.6%) and only 128 bytes when all were depleted. The active p95 moved in opposite directions between target layouts. Shared defensive p95 varied from 35.99 to 86.88 ms across runs. These timings do not justify dropping the reversed-input protection.

**Filtering.** PostgreSQL used a sequential scan and in-memory quicksort in all 18 plans. With 4,000 rows across banks, filtering before hydration reduced rows returned per target from 1,000 to 100 or zero in the two depleted histories. The scan still visited the full table. At 10 fully depleted rules, independent p95 was 1.88 ms for query-only and 2.26 ms for active SQL. No-match histories still fetched every target row. The large-history result warrants a follow-up using a Spring Data query with the defensive sort retained, particularly if depleted rows accumulate in practice.

**Contention.** With 1,000 active rules on independent banks, median defensive monitor-entry and evaluation p95s were 1.58 µs and 39.60 µs. Scanning 1,000 stage mismatches raised them to 313 µs and 831 µs. Shared no-match values were 480 µs and 1,107 µs. Unrelated banks can wait on the same monitor, but transaction p95 was tens of milliseconds. Percentiles cannot be added or subtracted to attribute that latency. Repeat the full profile on a quiet host before considering narrower locking and its implications for snapshot consistency.
