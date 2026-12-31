# M3 test strategy

**Proposed · 28 December 2026 · [Main c19989e](https://github.com/mhnuk2007/finsim/tree/c19989e0f80db37c06e98d7987d7b00486335713)**

Can an independent application prove what happened to an order after a lost reply, even if the store, financial engine and banks disagree temporarily? This strategy defines how to collect that proof, when to stop processing and what evidence permits a phase to advance.

## 1. Scope and authority

The [current roadmap](../roadmap.md) includes disputes, reconciliation and recorded replay. The expanded checkout track depends on [consultation #450](https://github.com/mhnuk2007/finsim/issues/450). If checkout is deferred, use completed transfer fixtures for the original commitments. Record the reduced scope before testing. Do not claim merchant, event or shipping coverage from transfer tests.

| Reviewed input | Role in this strategy |
|---|---|
| [SRS #451](https://github.com/mhnuk2007/finsim/pull/451) · [5ddca0e](https://github.com/mhnuk2007/finsim/blob/5ddca0e736cda2cb81ca0b80380ae3bbd1c848ec/docs/requirements/m3-application-sandbox.md) | Required behaviour, FR and NFR identifiers, cases A–F and groups T1–T6 |
| [SDD #452](https://github.com/mhnuk2007/finsim/pull/452) · [029887a](https://github.com/mhnuk2007/finsim/blob/029887af96fcce0be2c0ff324722d6b7cbdb1a48/docs/design/m3-application-sandbox.md) | Transaction boundaries, identity lookup, inbox, shipping policy and deadlines |
| [Correctness matrix #455](https://github.com/mhnuk2007/finsim/pull/455) · [428b813](https://github.com/mhnuk2007/finsim/blob/428b813b58b63f1b7100c787a6e69604aa800224/docs/testing/financial-correctness-matrix.md) | Expected effects, FC identifiers, source suites and evidence record |
| [Transition plan #456](https://github.com/mhnuk2007/finsim/pull/456) · [c40c461](https://github.com/mhnuk2007/finsim/blob/c40c461a75321681de1bf0b624b927541b863f32/docs/architecture/transition-plan.md) | Activation order, inherited checks, rollback and release decisions |
| [financial evidence report v1, #465](https://github.com/mhnuk2007/finsim/blob/264e6930fbe4656ba727413e81b1df7ca569a52a/docs/testing/financial-evidence-report.md) | Trusted plan, source bindings, manifest, restart proof, group rules and verdicts |

These are review baselines. Reconcile later changes against accepted ADRs and the [OpenAPI contract](../../contract/finsim-v1.openapi.yaml) before treating proposals as implemented. This document adds no tests, routes, migrations or CI jobs. All proposed results start **UNRUN**. Scope is synthetic, self-hosted and single-currency per checkout fixture. Institutional finality, live banking, hosted checkout, outbound webhooks and manual merchant capture are outside this release.

## 2. Test environments and evidence

Use JDK 21 and the Gradle wrapper. Use JUnit Jupiter and AssertJ for Java assertions, jqwik for generated cases, PostgreSQL Testcontainers with real Flyway migrations for persistence, and independent HTTP clients for application tests. Keep the store database separate. Use a fresh network, volume set, ports, participant processes, clock and fault state per parallel job.

| Layer | Exercise | Evidence and limits |
|---|---|---|
| Domain | Generate legal and illegal amount, state and claim sequences. Shrink failures and retain seed and minimal sequence | Pure invariants and model comparisons. No claim about database concurrency |
| Persistence | Commit with independent connections, race unique inserts, exercise version checks, rollback and deferred constraints | Read committed rows through a new transaction. Avoid a test-wide rollback that hides commit failures |
| Module and contract | Verify Spring Modulith and ArchUnit boundaries, request schemas, error codes, replay and current-state reads | Compare old clients against the candidate. Contract validation alone cannot prove financial effects |
| Orchestration | Drive existing API with scripted participant replies and faults before processing and after application | Call logs and traces distinguish retries from effects. Mock call counts cannot prove bank balances |
| End to end | Run Spring Boot store and Python client separately over HTTP using the same versioned cases and independent bank state | Capture bank effects, platform records and store decisions independently. Label simulated notifications and missing probes |
| Operational | Kill and restart processes, rehearse upgrades, reset and replay, inspect browser workflows | Retain restart boundaries, migration history, generation and shipping evidence. Distinguish full process death from a thrown exception |

### Execution topology and scope of proof

Freeze the plan before execution. Record the following dimensions separately under [#465](https://github.com/mhnuk2007/finsim/pull/465) §§2–5. A conformance run can terminate a real process while its peers are HTTP stubs. One execution-mode label cannot describe that combination.

| Dimension | Required evidence |
|---|---|
| Objective and selection | Case, branch, client, profile, systemUnderTest IDs, approved checks, candidate and test revisions, fixture reference, seed and ruleset |
| Environment and topology | Local or CI environment, unique component IDs, initiating, responding and observing roles, implementation revisions, capabilities and behaviour profiles. Record processGroup, persistence, storeGroup, shared dependencies and reset policy for each component |
| Inputs and isolation | Pinned run and generation, initial balances, virtual origin, actual clock changes, original commands, selected faults and barrier markers. Keep synthetic identifiers scoped to the execution |
| Interruption | NONE, SIMULATED_FAILURE or PROCESS_TERMINATION. Record the exact target, old and new process incarnations, supervisor proof, retained stores and original bindings. Keep response loss separate from process death |
| Recovery | NONE, ORIGINAL_OPERATION, ISOLATED_REPLAY or RECORDED_REPLAY. Issue distinct reports for restart and replay. A fresh reconstruction cannot prove continuity |
| Provenance | Authorize a component, observation method and boundary per assertion. Label controlled doubles, test probes and historical inputs. Verify the artifact producer and actual topology against the plan |

The driver issues commands and injects faults. Collectors only read. Check participant-owned applied legs, platform-owned transfer, hold and ledger evidence, commerce events, store decisions and receiver effects at their respective sources. Use independent connections to observe commits. Never infer independent storage from process separation or a shipment from a job. A stub profile cannot satisfy an independent participant gate.

### The observation protocol

1. Record revision, fixture version, seed, virtual clock origin, fault target, run and generation, opening balances, existing holds and opening journal references.
2. Before dispatch, persist the order, logical business reference and command identity. Record operation and leg bindings as they become available. Use redacted identifiers in reports.
3. Pause at the specified barrier. Read participant effects, transfer state, pending action, review flag, authorization, journal deltas, event positions and store evidence independently. Repeat after repair and after replaying the command.
4. Count applied operations separately from requests, retries, status queries and deliveries. Compare exact scale-eight amounts and currency, balanced postings per journal and currency, account deltas and reservations. Exclude opening entries. A balanced duplicate is a failure.
5. Preserve original evidence before cleanup. Capture conflicting observations even if later repair succeeds. A balance alone cannot prove that a particular operation completed.

Use the following interpretation throughout. A transfer may be UNKNOWN while banks already show final balances. A hold changes availability before posting. An accepted HTTP command proves admission only. A delivery proves receipt only. A store decision proves local intent to ship. Independent receiver evidence is required to claim an external shipment count.

## 3. Coverage and phase gates

### Inherited M2 regression baseline

Run every baseline branch in the matrix. Keep matrix fixtures unchanged. In particular, the [ADR 0001 fixture](../../contract/fixtures/adr0001-unknown-recovery-cases.json) sends USD 100 between accounts opening at 1,000 and 500. The M3 checkout examples below use different balances.

| Matrix rows | Regression emphasis |
|---|---|
| FC-001, FC-002a, FC-002b, FC-003a, FC-003b | Happy path and both sides of the response-loss boundary for debit and credit |
| FC-004, FC-005a, FC-005b, FC-006a, FC-006b | Reversal, refusal, inconclusive evidence and simultaneous resolution under [ADR 0001](../adr/0001-resolving-unknown-transfers.md) |
| FC-007a, FC-007b, FC-008 | Identical replay, simultaneous first admission, conflicting payload and operation identity |
| FC-009a, FC-009b, FC-009c, FC-010a, FC-010b | [Hold protection](../architecture/authorizations.md), deferred expiry, interrupted completion and stale ownership |
| FC-015a, FC-015b, FC-016, FC-017 | [Lifecycle isolation](../architecture/simulation-lifecycle.md), failed restore, [ledger](../architecture/ledger.md) constraints and projection equivalence |
| FC-018, FC-019, FC-020 | ATM compensation, uncertain dispense and exact input validation |

Explicitly close three evidence gaps before claiming full baseline coverage. Race simultaneous first submissions rather than sequential replays. Kill a worker after a participant effect and verify independent counts after restart. Send the raw decimal token or string required by each contract for `1.0000000000000001` without client rounding and verify rejection with zero effects. Record the transmitted representation.

### Proposed additional transfer regressions

Exercise matrix §3 with fresh fixtures. Keep these proposed additions distinct from the inherited list in transition plan §3. Track their scope and results separately until adopted. Carry relevant evidence into T2 for FR-08 and NFR-01/02, and measure progress under NFR-07. The same-run tests do not replace cross-run isolation under NFR-04.

| Branch | Deterministic exercise and oracle |
|---|---|
| FC-025a | Block A's original credit lookup after an applied credit loses its reply. Race recovery twice. Use unrelated funded B on separate institutions. Observe B's committed settlement while A is still blocked, then release A and verify one original completion each |
| FC-025b | Repeat on disjoint accounts at one institution. Gate A only, outside shared fixture locks. Record lock owners, pool occupancy and progress of B to distinguish a harness bottleneck from platform-wide serialization |
| FC-025c | Keep A's credit status unavailable through the configured retry budget while B commits on a healthy route. Prove UNKNOWN / RETRY_CREDIT, no inferred failure and no replacement. Restore lookup and verify original effects once. Inspect hold protection only in a separately declared authorization variant |
| FC-026 | Race distinct debits of USD 50 and 30 from one USD 70 account. Use separate transactions and a common start barrier. Permit safe serialization. Reconcile the winner's debit, matching credit, losing rejection, recipient balances and one journal against the frozen joint rule |

### Expanded M3 track

A gate inherits earlier checks. Rows below assign first responsibility. Re-run cross-phase scenarios with actual implementations as they become available. A labelled 3A harness pass cannot satisfy a later product gate.

| Phase and SRS group | Requirements | Required demonstration |
|---|---|---|
| 3A · T1 | FR-01, FR-02, FR-03 | Start from clean fixtures. Reject a missing capability before dispatch. Run A, B and F with both clients on existing platform APIs. Label harness steps. Swap a deterministic adapter between independent orders without changing store logic |
| 3B · T2 | FR-04, FR-05, FR-06, FR-07, FR-08 | Reject unauthorized destinations, invalid aliases, currency and amounts. Exercise FC-022 and FC-024 with equivalent, conflicting and competing keys. Recover by original identity or visibly block |
| 3C · T3 | FR-09, FR-10, FR-11, FR-12, FR-13 | Exercise FC-011a, FC-011b, FC-011c, FC-011d and FC-024. Verify full collection, cancellation races, partial-capture review, event repair, cursor recovery and zero fulfilments after a reversed checkout |
| 3D · T4 | FR-14, FR-15, FR-16, FR-17, FR-18 | Run FC-012, FC-013, [FC-027](#g-partial-refund-recovery-after-lost-acknowledgement-and-merchant-restart) and FC-021. Verify return capacity, logical refund identity, merchant restart recovery, atomic imports and immutable review history |
| 3D then 3E · T5 | FR-19, FR-20, FR-21 | Open and reserve a dispute in 3D. Complete FC-014a and FC-014b in 3E with representment, arbitration, linked adjustments and virtual deadlines |
| 3E · T6 | FR-22, FR-23, FR-24 | Execute FC-023, introduce a known divergence, compare fresh runs and test reset exclusion, stale deliveries and recovery restrictions |

## 4. Reference experiments A–F

Use a versioned, machine-readable shared M3A reference fixture (following `contract/fixtures/adr0001-unknown-recovery-cases.json`) consumed by both the Spring Boot store and the Python HTTP client — covering scenario definitions, opening balances, virtual clock origin, fault configuration, expected participant effects, journal expectations and fulfilment counts. Label each observation with its source (`participant`, `platform`, `merchant`, or `harness`), which is especially important in **Scenario F** where participant balances return to opening values while the platform still holds an unresolved reversal and protected reservation.

Use independent fresh USD fixtures for each client and branch. Buyer opens at 100 and merchant at 20. Attempt 50 without fees. Derive expected balances from the scenario, never from the API response under test.

### A. Lost bank reply

Hold 50, apply both legs and drop the destination reply. Make the credit status inconclusive while debit is confirmed. Assert UNKNOWN with the reservation intact and no fulfilment. Restore status lookup and resolve twice. Require one debit, one merchant credit, one HOLD_CAPTURE journal, zero remaining hold, balances 50/70 and one eligible fulfilment. Replay the original capture key and ensure an older response cannot overwrite a newer inspection.

### B. Lost store notification

Suppress first delivery. Inspect confirmed payment version 4 and schedule one eligible fulfilment. Deliver the same logical success event twice using distinct delivery attempts, then deliver version 3. After each observation assert no state regression, recollection or extra shipping job. In the linked refund variant return 15 once and verify balances 65/55 and net deltas −35/+35 independently.

### C. Competing and repeated refunds

After returning 15, release claims for 25 and 20 together against capacity 35. Force each winner in separate runs. With 25 reserved and its reply lost, capacity is 10. Confirming success keeps 10 available. Definitive failure releases the reservation and restores 35. Verify the losing request has no effect.

In fresh runs retry the same 15 return using the same collection and `businessRef` with a new command key. Equivalent input recovers the original refund with capacity 35. Changed input conflicts without mutation. Two distinct references for 15 each can succeed, leaving balances 80/40 and capacity 20. Also test a full refund and reject any excess.

### D. Dispute and return overlap

Reserve a dispute of 20 without moving money. Reject a return of 35. Return 30, then award 20. Hold capacity while adjustment status is uncertain. Repeat the decision using identical and different keys. Verify one posted adjustment, balances 100/20 and zero capacity. In the rejection branch capacity returns to 20. Reverse the admission order to prove earlier refund reservations survive competing claims.

Submit a response one supported clock tick before the deadline, exactly at it and one tick after. Only the first is timely under the proposed rule. Restart with an overdue timer. Check one decision, actor, case version, reason, causal order and evidence. Correct a posted adjustment through a new linked record. Keep disputed correction capacity under review until policy is approved.

### E. Independent statement

Supply versioned JSON from a separate fixture covering a complete, half-open booking window. Include the lower boundary and exclude the upper boundary. Compare from the same account perspective. Use a matching T1, repeated T1 business row, T2 amount 14 against 15, ambiguous T3, external-only T4 and internal-only T5. Assert the six classifications, retained candidates and rationale. An unavailable source produces incomplete evidence.

Repeat the same statement without duplicate cases. Change content under its existing identity and expect conflict. Mix one valid and one malformed row in a new statement and require row diagnostics with no accepted rows. Append a discrepancy review and verify source data, journals and balances are unchanged.

### F. Lost reversal acknowledgement

FC-024 extends FC-005a. Run the sequence with Spring Boot and Python in separate fixtures. In 3A record which operations the harness performs. In 3B verify durable binding and competing keys. In 3C verify the store and event path.

| Barrier | Action | Required observation |
|---|---|---|
| Before capture | Record order, run, authorization, transfer and original leg identities as assigned | Buyer hold 50, no shipment |
| Debit committed | Apply debit, definitively reject destination credit | Participant balances 50/20. No successful collection |
| Reversal applied | Drop reply for the source reversal and withhold status | Participant balances 100/20. Platform remains UNKNOWN / REVERSE_DEBIT. Hold remains 50 |
| Worker stopped | Restart with durable state, fence prior owner, retry same order under original and new keys | No replacement attempt, destination credit retry, premature release or fulfilment |
| Evidence restored | Resolve the original transfer twice using its original reversal identity | Both resolutions report REJECTED. One applied debit, one applied reversal and zero applied merchant credits |
| Before retry eligibility | Inspect authorization separately and release any eligible remainder | Zero reserved, no successful capture journal, zero collection, zero fulfilment decisions and zero shipping jobs |

Stop before another purchase. Verify zero net movement per account and the link to the original reversal. If a platform restart changes the active run, quarantine the old operation. A fresh run cannot substitute for evidence of recovery in the original run.

### G. Partial refund recovery after lost acknowledgement and merchant restart

[FC-027](financial-correctness-matrix.md#scenario-g--partial-refund-recovery-after-lost-acknowledgement-and-merchant-restart) extends Scenario C (`FC-012` and `FC-013`) under [FR-14 and FR-15](../requirements/m3-application-sandbox.md#3d--refunds-and-reconciliation) and [traceability](../requirements/m3-traceability.md#4-functional-requirements) with an end-to-end merchant restart and notification race. Use a separately labelled USD 100 fixture (`m3d-usd100-partial-refund-restart`) so the USD 50 examples in A–F remain reproducible. Run a synthetic Spring Boot reference store backed by its own PostgreSQL database against a connected FinSim sandbox and two independent synthetic participants, with buyer opening at USD `200.00000000`, merchant opening at USD `50.00000000`, single currency `USD`, zero fees and `"provenance": "SYNTHETIC"`. All planned branches start **UNRUN**.

Keep the actual financial outcome in FinSim and the participants explicitly separate from the merchant application's durable knowledge across restarts:

- Original refund identity (`businessRef` and FinSim `refundId`) survives merchant and worker restarts.
- An applied or uncertain USD 40 refund continuously protects return capacity (`A = C - (Pr + Rr + Pc + Rd) = 60.00000000`), counting the reservation and its settled posting at most once.
- A competing distinct USD 61 refund cannot reserve capacity, create work or move funds while the original USD 40 refund is unconfirmed at the store.
- Recovery converges across command retries, delayed/duplicate inbox deliveries and a second restart to one USD 40 refund and USD 60 remaining capacity.

#### Acceptance matrix

| Stage or interruption barrier | FinSim, participant and ledger durable state | Merchant store durable state and knowledge | Observable evidence and permitted next action |
|---|---|---|---|
| 1. Confirmed USD 100 collection and pre-dispatch persistence | Order `ORDER-2001` intent `pi-2001` is `PAID`; collection `col-2001` holds `100.00000000` USD (`tx-1001`, one `HOLD_CAPTURE` journal). Participant balances are `100.00000000` / `150.00000000` with zero hold and `A = 100.00000000` | Store commits `ORDER-2001` (`PAID`, one fulfilment decision), `col-2001`, refund `businessRef` (`REFUND-2001-A`), amount `40.00000000` USD and original command key `K1` in PostgreSQL (`UNCONFIRMED`, `refundId` unknown) before HTTP | Store database row predates outbound `POST /api/v1/commerce/refunds`. Permitted: dispatch `REFUND-2001-A` with `K1` |
| 2. Refund applied, HTTP reply dropped, event delayed, merchant stopped | FinSim admits `REFUND-2001-A` (`rf-2001`, claim `clm-2001`, operation `op-2001`, return transfer `tx-2001` referencing `tx-1001`). Merchant debit `40.00000000` and buyer credit `40.00000000` apply (`140.00000000` / `110.00000000`), one balanced return journal posts, `Pr = 40.00000000`, `Rr = 0.00000000`, `A = 60.00000000`, and outbox `refund.succeeded` commits but inbox delivery remains delayed. *(In the engine-uncertain sub-barrier before credit proof, `rf-2001` is `UNCERTAIN` with `clm-2001` `RESERVED`, `Rr = 40.00000000`, `Pr = 0.00000000` and the same `A = 60.00000000`.)* | HTTP acknowledgement is dropped and the Spring Boot store terminates (`PROCESS_TERMINATION`) before recording confirmation. Store PostgreSQL stays intact with `REFUND-2001-A` still `UNCONFIRMED`, `refundId` unknown, zero refund `event_receipt` rows and unchanged `inbox_checkpoint` | Actual financial outcome (`40.00000000` applied or reserved, `60.00000000` remaining) diverges from merchant knowledge (`UNCONFIRMED`). Supervisor witnesses store process exit. Permitted: test competing claim or restart store on retained DB; never infer non-execution from missing store confirmation |
| 3. Competing distinct USD 61 refund before store confirmation | Request `REFUND-2001-B` (`61.00000000` USD, key `K_COMPETE`) locks `col-2001`, reads committed claims (`40.00000000` consumed, `60.00000000` available) and rejects with `409 RETURN_CAPACITY_EXCEEDED`. Zero `refund`, `return_claim`, `engine_binding`, work item, `refund.*` event, participant call or journal write for `REFUND-2001-B` (only scoped refusal receipt on `K_COMPETE`) | `REFUND-2001-A` remains `UNCONFIRMED`; `REFUND-2001-B` is recorded as definitively refused (`409`) without reserving or moving funds | Compare pre/post claim rows, ledger count and participant balances (`140.00000000` / `110.00000000`, `A = 60.00000000`). Replaying `K_COMPETE` replays the original `409` receipt. Permitted: restart store and recover `REFUND-2001-A` |
| 4. Merchant restart and command-identity probes (`K1`, `K2`, `K3`) | All three probes target `col-2001` and `REFUND-2001-A`: `K1` (original key, `40.00000000`) replays original receipt for `rf-2001`; `K2` (new key, equivalent `40.00000000` / `40.00`) binds a second command receipt to the **same** `rf-2001` (`200`) without consuming remaining `60.00000000` capacity; `K3` (changed amount, e.g. `45.00000000`, or `K1` with changed payload) fails with `409 REFUND_REFERENCE_CONFLICT` / `409 IDEMPOTENCY_CONFLICT` and zero mutation | New store incarnation starts on intact PostgreSQL (`recordPresent = true` for `ORDER-2001` and `REFUND-2001-A`), discovers unconfirmed `REFUND-2001-A` and binds `rf-2001` without minting a replacement `businessRef` | Verify one `refundId` (`rf-2001`), one `claimId` (`clm-2001`), one `operationId` (`op-2001`), `D/C/R = 1/1/0` and `A = 60.00000000`. Permitted: follow `GET /api/v1/commerce/refunds/rf-2001` and synchronize with inbox delivery |
| 5a. Branch `G1` — retry before delayed delivery | FinSim serves `rf-2001` (`SUCCEEDED`) on retry and `GET`, then releases the delayed `refund.succeeded` event on `GET /api/v1/commerce/events` | Store confirms `REFUND-2001-A` (`rf-2001`) via command recovery + `GET` first; when `refund.succeeded` arrives afterward, store commits `event_receipt` and `inbox_checkpoint` atomically and marks the receipt `PROCESSED` / `IGNORED` as already applied | Barrier proves store confirmation commits before event page fetch. One store refund completion, one receipt, zero extra financial calls |
| 5b. Branch `G2` — delayed delivery before retry | FinSim delivers `refund.succeeded` (`eventId = evt-rf-2001`) before the store retry worker dispatches | Store poller commits `PENDING` `event_receipt` and advances `inbox_checkpoint`, inspects `GET /refunds/rf-2001` outside DB locks and confirms `REFUND-2001-A`; the woken retry worker sees confirmed `rf-2001` (or replays `K1`) without creating another return | Barrier proves inbox receipt/checkpoint and order-refund update commit before retry worker execution. One store refund completion, one receipt, `A = 60.00000000` |
| 5c. Branch `G3` — concurrent retry plus duplicate delivery | FinSim serves retry/`GET` concurrently with two deliveries of `evt-rf-2001` carrying distinct `deliveryId`s | Unique `(consumer, stream, event_id)` constraint and row/version guard on `REFUND-2001-A` serialize the retry worker and inbox processors into one durable confirmation and one logical receipt | Zero duplicate store completions, credit notes or refund transfers; diagnostic delivery attempts remain distinguishable from the single logical `eventId` |
| 6a. Unavailable or conflicting evidence during recovery | **Unavailable:** status/binding lookup withheld (`UNCERTAIN` with `RESERVED` `40.00000000`, or `LookupResult.Unavailable` / `503`); `Rr = 40.00000000` and `A = 60.00000000` remain protected across retry exhaustion, lease expiry and virtual clock advance. **Conflicting:** `LookupResult.Conflict`, contradictory duplicate event payload or statement amount/unmanaged-return mismatch sets `reviewRequired` / `capacityReviewRequired` and blocks unsafe new claims (`409 RETURN_CAPACITY_REVIEW_REQUIRED`) without releasing `40.00000000` | Store retains `REFUND-2001-A` as `UNCONFIRMED` / `RECOVERY_PENDING` (when unavailable) or `REVIEW_REQUIRED` (when conflicting), never releasing local expectation, fabricating rejection or issuing a new `businessRef` | Competing `61.00000000` USD request still fails during uncertainty. Permitted: retry bounded read-only observation (unavailable) or pause for operator/owner evidence inspection (conflicting); complete only after authoritative `GET /refunds/rf-2001` and engine transfer/ledger proof agree |
| 6b. Second restart during recovery | FinSim retains `col-2001`, `clm-2001`, `rf-2001`, `op-2001` and outbox history unchanged across original `simulationRunId` and `generation` | Terminate store a second time after committing `PENDING` `event_receipt` + `inbox_checkpoint` (or after binding `rf-2001` while still `UNCERTAIN`) and before local completion. Restart with no further FinSim delivery; fence prior worker epoch, rediscover pending work from PostgreSQL alone, observe restored authoritative `SUCCEEDED` evidence and commit local completion once | Second supervisor exit/start proof and `recordPresent = true` across all protected store and platform records. Proves recovery without redelivery or duplicate financial effect |
| 7. Post-recovery repeat reads, event redelivery and reconciliation | Repeat `GET /refunds/rf-2001`, `GET /payment-intents/pi-2001`, `K1`/`K2` replays, redelivery of `evt-rf-2001` and out-of-order older `refund.created` / `refund.uncertain` versions. Import independent synthetic participant statement for the half-open booking window: `MATCHED` (`FINAL_FOR_WINDOW`), zero discrepancies | `ORDER-2001` stays `PAID` (one original fulfilment decision, zero reopened attempts) with exactly one completed `40.00000000` USD refund (`rf-2001`) and one `PROCESSED` logical success receipt; older redeliveries are ignored without regression | Store, FinSim commerce (`collectedAmount = 100.00000000`, `postedRefundAmount = 40.00000000`, `reservedRefundAmount = 0.00000000`, `availableReturnAmount = 60.00000000`), participants (`140.00000000` buyer / `110.00000000` merchant, `D/C/R = 1/1/0`), ledger (original `100.00000000` capture journal + one balanced `40.00000000` return journal linked to `tx-2001` and `tx-1001`) and reconciliation agree |

#### Verdict evidence requirements

Evaluate each Scenario G branch under [financial-evidence-report.md](financial-evidence-report.md) (`PROCESS_TERMINATION` and `ORIGINAL_OPERATION`) using independent read-only collectors. Keep all planned branches **UNRUN** until executable endpoints, store persistence and independent probes exist.

| Verdict | Required evidence and evaluation rule |
|---|---|
| `UNRUN` | Frozen Scenario G branch definition and `m3d-usd100-partial-refund-restart` fixture reference with no `attempt`, no `checks` entries and no fabricated artifacts |
| `PASS` | Validated `EXECUTION_EVIDENCE` bundle proving: (1) supervisor exit/incarnation markers and `recordPresent = true` across both restarts for store order, store refund command, store `event_receipt` / `inbox_checkpoint`, and FinSim `collection`, `return_claim`, `refund` and `engine_binding` in the same `simulationRunId` and `generation`; (2) buyer bank (`+40.00000000`, count `1`) and merchant bank (`-40.00000000`, debit count `1`, reversal count `0`) applied leg probes; (3) FinSim ledger preserving the `100.00000000` capture journal plus exactly one balanced `40.00000000` return journal linked to `tx-2001`; (4) FinSim commerce reporting one `rf-2001` (`SUCCEEDED`) across `K1`/`K2`, `409` conflict on `K3`, `409` refusal with zero claim/effect on USD 61, `postedRefundAmount = 40.00000000`, `reservedRefundAmount = 0.00000000` and `availableReturnAmount = 60.00000000`; (5) store PostgreSQL showing one completed USD 40 refund on `ORDER-2001`, one original fulfilment, deduplicated inbox receipts and consistent checkpoint; and (6) independent statement import reporting `MATCHED` (`FINAL_FOR_WINDOW`) with zero unintended writes |
| `FAIL` | Any observed contradiction — including a second `refundId` under `K2`, state mutation on changed amount `K3` or redelivery, any reservation or leg effect from the USD 61 request, double-counting `Rr` and `Pr` (`20.00000000` available) or premature capacity release during uncertainty (`100.00000000` available), duplicate USD 40 leg or balanced duplicate journal, extra fulfilment decision, or `recordPresent = false` after restart — overrides missing readings |
| `INCOMPLETE` | Zero contradictions, but any mandatory observation is `UNAVAILABLE` or `NOT_COLLECTED` (such as missing independent participant leg counts, missing store inbox receipt/checkpoint probe, missing supervisor continuity proof for either restart, or an incomplete/unverified statement export window where reconciliation must withhold absence claims and report `INCOMPLETE` / `PROVISIONAL`) |

#### Cross-checked open decisions

Production refund endpoints and the Spring Boot reference store remain separate implementation work gated on [consultation #450](../README.md#6-foundation--m3-sandbox-docs-proposed--under-consultation) and the open ADR proposals indexed in [docs/README.md §5](../README.md#5-architecture-decision-records-accepted). Pin the adopted outcomes of the following open decisions in the Scenario G test definition before moving any branch out of **UNRUN**:

| Open proposal | Cross-checked Scenario G constraint | Open decision to pin before execution |
|---|---|---|
| ADR 0010 (`#459`, operation identity and recovery) | Bind `(environmentId, merchantId, simulationRunId, collectionId, businessRef)` before dispatch; preserve `LookupResult` (`Found`, `NotFound`, `Conflict`, `Unavailable`) so `Unavailable` retains uncertainty and `Conflict` blocks automation | Whether automatic refund execution after internal `NotFound` is enabled in M3D once all four §4 safeguards (pinned target/payload, atomic same-key engine claim, downstream leg deduplication across the retry window, and no bypassed unresolved effect) are proven, or stays fail-closed in operator review initially |
| ADR 0013 (`#464`, transactional outbox and merchant inbox) | Commit `refund.*` transitions atomically with claim/refund state; commit store `PENDING` `event_receipt` rows with `inbox_checkpoint`; rediscover pending receipts after restart without redelivery (`EV-033`) and deduplicate `eventId` across distinct `deliveryId`s (`EV-020`, `EV-031`) | Final OpenAPI envelope for `refund.created`, `refund.uncertain`, `refund.succeeded` and `refund.rejected`, and the refund inventory or retained-event traversal contract required when recovering an expired cursor (`410 CURSOR_EXPIRED` at high-water mark `H`) on streams carrying `refund` resources |
| ADR 0015 (`#470`, refund and return capacity) | Enforce `A = C - (Pr + Rr + Pc + Rd)` under `SELECT ... FOR UPDATE` on `collection` with fresh post-lock claim reads (`RF-035`), atomic `RESERVED` → `POSTED` conversion (`RC-04`–`RC-08`), new-key equivalence recovery (`RF-016`) and changed-amount conflict (`RF-017`) | Final HTTP status and receipt contract on `POST /api/v1/commerce/refunds` (`202` new admission vs `200` existing logical return under `K2`, durable `409 RETURN_CAPACITY_EXCEEDED` replay on `K_COMPETE` before `businessRef` lookup per `RF-024`, and `409 RETURN_CAPACITY_REVIEW_REQUIRED` when capacity evidence is under review), plus confirming no public refund cancellation route in M3D |
| ADR 0016 (`#471`, statements and reconciliation) | Keep reconciliation read-only (`RI-05`, `RI-06`); match the settled USD 40 return once (`MATCHED`) over a complete half-open window without net-balance shortcuts | Activation of the `MERCHANT_RETURN` statement profile (versus `PARTICIPANT_ACCOUNT` if merchant checkout is deferred), `PROVISIONAL` vs `INCOMPLETE` comparison assessment while a refund remains `UNCERTAIN` at the cut, and per-import pending admission fences (`SR-084`) blocking new claims during overlapping return verification or unmanaged-return discrepancies |

## 5. Deterministic interruption and concurrency tests

Instrument test-only barriers at durable boundaries. Wait for an observed commit or participant marker, interrupt the target process, restart using preserved storage, then release competing work in the prescribed order. Use bounded waits and capture diagnostics on timeout. Avoid sleeps as evidence of ordering. Repeat both winners where applicable. Disable all test controls outside isolated fixtures.

| Interruption or race | Assertion |
|---|---|
| Store persists command before HTTP, or acceptance response is lost | Reuse original key and inspect the same order. A different key cannot bypass one active attempt |
| Dispatch starts before transaction ID reaches caller | Inspect engine-owned binding with scope and payload. Missing lookup or expired lease cannot authorize redispatch. Preserve diagnostics when blocked |
| Participant processes before local completion | Resolve original operation with stable leg identities. Resume the previous worker after recovery and prove it cannot publish stale completion |
| Engine commits before commerce | Repair collection and logical event once without a second capture |
| Cancellation competes with confirmation | Force cancellation first and dispatch first. Never report safe cancellation while collection remains possible. Unexpected partial capture requires review and blocks a replacement full charge |
| Concurrent event writers | Pause earlier writer before commit, start later writer, then commit or roll back the first. A committed cursor cannot skip an earlier event |
| Receipt and checkpoint commit before order processing | Restart without redelivery. Discover pending receipt and complete one decision and job. Redeliver and retain counts of one |
| Partial refund ack lost before merchant restart (`FC-027`) | Exercise `G1` (retry before delayed `refund.succeeded`), `G2` (delivery before retry), `G3` (concurrent retry plus duplicate delivery), competing excess refund (`61` vs `60` remaining) and a second restart mid-recovery on the USD 100 fixture |
| Store reads PAID v4, then full refund or dispute v5 commits | Delay v5 until after local decision. Test known-before-decision blocking, queued-job cancellation where possible, uncertain shipment investigation and already-dispatched review independently |
| Shipping receiver acts before reply | Query the stable shipping reference before retry. Suspend if no deduplication or lookup is available. Verify receiver effects separately |
| Cursor invalid, expired or stale | Reject wrong scope or generation. On expiry scan stable pages at a fresh high-water mark while adding a transition. Resume after the mark and reconcile outstanding orders without gaps |

For FC-025a–c use the matrix's USD 100/20 pairs, funded 50 and 30 transfers, separate identities and scoped fault targets. Capture causal proof of A blocked, B committed and only then A released or lookup restored. For the outage variant also witness exhaustion before restoration. Bound the wait and always unblock during cleanup. A completion after cleanup cannot satisfy progress. A verified violation of a frozen bound fails. A broken observation barrier leaves the claim incomplete absent contradiction. Recheck participant counts and account postings after resolution and terminal replay.

For FC-026 use #465 §6 `SHARED_ACCOUNT_SINGLE_WINNER` revision 1. Bind the four inputs (a-terminal, b-terminal, closing-nonnegative, debits) to raw observations. Recompute the two permitted tuples from matrix §3, including exact recipient deltas. Force both winners in separate controlled schedules as well as the free race. Include a negative evaluator control where A wins but 40 remains. Reject both failures on the healthy fixture. Never pick an expected branch after the race.

For the proposed commerce path, retain [ADR 0010](https://github.com/mhnuk2007/finsim/pull/459) §4 and [ADR 0011](https://github.com/mhnuk2007/finsim/pull/460) eligibility. Exercise [ADR 0012](https://github.com/mhnuk2007/finsim/pull/461) CM-017–020, CM-024 and CM-041 separately for stale owners, delayed originals and nested permit interruption. Pair with [ADR 0013](https://github.com/mhnuk2007/finsim/pull/464) EV-009–012, EV-033 and EV-035 for stream order, restart without redelivery and stale receipts. A resumed paused worker is a fencing test. It cannot establish a process restart.

Before claiming 3B recovery readiness for 3C automatic capture, terminate the declared recovery process after a witnessed commit and restart with original durable storage. For each protected record, freeze a recordPresent FLAG at the restart barrier. Verify the same run, generation, store and operation, old process exit, new incarnation and absence of destructive reset. Authoritative record loss fails. An unavailable probe is incomplete unless another fact contradicts the plan. Quarantine work when the original context cannot be recovered. A safe block proves only the approved blocked path. It does not prove successful resumption.

Hold bank HTTP responses open and verify unrelated orders can progress and database connections are returned. Capture lock waits, owner version and transaction boundaries. The last-confirmed-observation rule permits a local decision before delayed v5 becomes known. It cannot guarantee cancellation of a shipment already dispatched.

## 6. Replay, isolation and quality gates

| Requirement | Method and evidence |
|---|---|
| NFR-01 Correctness | Require zero duplicate effects and decisions. Generate partial claims and interleavings. At every step subtract each reserved or posted claim exactly once from the collection and assert non-negative capacity |
| NFR-02 Recovery | Exercise section 5 at process boundaries. Require safe progress or a durable blocked case with original scope, missing evidence and a documented recovery route |
| NFR-03 Repeatability | Execute each reference scenario three times from fresh fixtures. Compare normalized evidence and report the first mismatch |
| NFR-04 Isolation | Run two parallel jobs with identical keys and references but different faults and clocks. Require separate balances, events, cursors, case records and shipping evidence |
| NFR-05 Data and access | Gate early at M3B/T2 (merchant ownership, command/resource scope, operator separation, original-run isolation) and M3C/T3 (event delivery and cursor ownership), extended by T5/T6. Deny wrong-merchant reads, cross-run commands, forged destinations and store access to controls. Advance virtual time independently of credential validity. Scan logs, traces and exports for seeded synthetic secret markers |
| NFR-06 Compatibility | Exercise both HTTP clients without a required SDK, existing platform clients, four mandatory participant operations, optional ATM behaviour, schema examples and module boundaries |
| NFR-07 Performance | Establish baseline after 3A. Freeze regression budgets before release evaluation. Compare equivalent hardware, dataset, concurrency, warm-up and duration. Report throughput, p50/p95/p99, errors, backlog age and drain time under normal and faulted load |
| NFR-08 Usability | Observe at least three first-time users from installed prerequisites to verified payment. Target a median of 15 minutes or less. Record downloads separately, assistance and unsuccessful attempts |
| NFR-09 Operability | Reconstruct one order through intent, attempt, transfer, legs, journal, event and store decision using sanitized references. Attach recovery diagnostics for a blocked case |
| NFR-10 Accessibility | Complete reference UI flows by keyboard. Check visible focus, readable text status, error recovery and announcements without colour dependence. Record browser and assistive technology used |

For replay, preserve fixture and rule versions, seed, ordered commands, fault draws, participant observations, virtual time changes and delivery barriers. Normalize generated IDs by mapping their relationships, never by dropping them. Compare exact signed deltas, reservations, journal and correction links, case transitions, event order and fulfilment counts. Keep the trusted plan fixed and inject controlled defects — a duplicate debit, a balanced duplicate journal, or a posting to the wrong account — into separate synthetic runs, collecting each resulting observation with valid artifact bindings. Verify each reaches the corresponding financial assertion, produces `FAIL`, and identifies the first mismatch. Separately test a report that alters expected values and verify it is rejected as invalid input before financial evaluation (matching §9 and #465 §6). Reject incompatible manifests before execution. Report recorded stub playback separately from independent execution.

## 7. Upgrade, rollback and lifecycle rehearsals

1. Run clean installation and upgrade from a populated prior schema on disposable PostgreSQL. Preserve Flyway checksums, history, opening positions, pending references and previous API responses. Verify startup with new writers disabled.
2. Test the previous binary against the expanded schema before declaring binary rollback safe. Verify old clients against the candidate. Roll back before new writes in an isolated fixture. If incompatible, require a forward repair.
3. Rehearse the transition plan after an ambiguous effect using F, after a refund using C and after a receipt checkpoint using B. Stop admission, fence old workers and retain compatible recovery readers. Compare exact effects before reopening one isolated fixture.
4. Attempt reset and restore with unresolved capture, return, adjustment and shipping work. Require exclusion. Before cross-system coordination exists, prohibit these operations on active commerce fixtures. Verify stale workers and deliveries cannot mutate a new run.
5. Exercise pre-commit abort separately from post-commit FAILED_RESTORE. Block financial dispatch until documented recovery. Reject foreign-boot snapshots. Never use an engine snapshot to rewind bank or store effects.

A rollback passes only after the original evidence is reconciled and affected gates are repeated. Never delete a claim, rewind an unrelated database or release a hold to make a test pass.

## 8. Execution and CI

### Available on the reviewed baseline

From the repository root with JDK 21 and Docker available, run the relevant checks from [CI](../../.github/workflows/ci.yml). The focused command below selects representative existing suites. Use the full suite list in matrix section 5 for baseline verification.

```sh
./gradlew spotlessCheck
./gradlew :finsim-api:test --rerun-tasks \
  --tests '*.Adr0001StubBankRecoveryIntegrationTests' \
  --tests '*.AuthorizationLifecycleIntegrationTests' \
  --tests '*.StaleInProgressRecoveryIntegrationTests' \
  --tests '*.SimulationLifecyclePersistenceIntegrationTests'
./gradlew build
npx --yes @stoplight/spectral-cli@6 lint --ruleset .spectral.yaml contract/finsim-v1.openapi.yaml
```

Inspect test XML under `finsim-api/build/test-results/test/` for skipped suites and failures. Run applicable web, Playwright and documentation jobs using their workflow prerequisites. Existing Cockpit tests do not certify the proposed reference store.

### Proposed execution schedule

| Trigger | Selection | Accountable reviewer |
|---|---|---|
| Implementation PR | Changed invariants, contract examples, module boundaries, focused PostgreSQL tests and affected FC rows | Component maintainer |
| Integrated candidate | Inherited baseline, both clients, A–F, independent participants, forced races and crash recovery | Integration reviewer |
| Scheduled or pre-release rehearsal | Three fresh executions, parallel isolation, replay divergence, load, upgrade and rollback | Release owner |
| Phase promotion | All applicable evidence plus manual accessibility and onboarding observations | Maintainer reviewing the delivery issue |

Keep deterministic failures reproducible locally without paid services. Split expensive suites by fixture ownership. A failed run remains in the report even if a retry passes. Preserve seeds and the first failure before cleanup. Assign an owner and regression issue for flaky results. Quarantine cannot satisfy a mandatory check.

### Cross-language execution plan

1. Start with the four version 1 ADR 0001 cases (FC-002a, FC-002b, FC-003a, FC-003b) on the Spring stub profile. Freeze USD 1,000/500 and a transfer of 100. Require operation-specific journal deltas and applied leg counts after resolution and again after terminal replay.
2. Run Java → Python independently, then Java → Python → Node.js → Go → Java as four directed pairs. The first four independent runs are included in the 16-run rotation. Keep a changed seed or opening state in a separately versioned fixture.
3. Expand to all 12 directed pairs of different implementations, four cases each (48 total including the rotation). Four same-language pairs in distinct instances add 16 for an optional 64. Exclude stubs, restart, merchant and contention variants from these totals. Missing measurements cannot become a PASS.
4. Measure costs before making full coverage mandatory. Start with focused checks on relevant PRs and propose scheduled full runs. Keep Spring Boot store and Python application client evidence separate from bank language combinations.

## 9. Evidence and promotion

Validate raw UTF-8 first, rejecting duplicate keys, noncanonical integer tokens and lossy conversions. Validate Draft 2020-12 structure next. Independently recompute typed comparisons, causal ordering, continuity and group predicates from the pinned plan and artifacts. Verify exact scale-eight money and authoritative source bindings. Reject substituted expectations, invalid inputs and unsupported verdicts. Exclude ILLUSTRATIVE reports from promotion. Treat an unavailable observation as missing with a reason, never as zero.

Attach the versioned EXECUTION_EVIDENCE report, immutable manifest references, evaluator identity and attempt chain in [#458 §8](https://github.com/mhnuk2007/finsim/pull/458). Aggregate only the selected eligible attempts under #465 §6. Preserve failed attempts and their disposition. Use the matrix evidence record for each client, case branch and revision. Link the requirement, accepted ADR where applicable, implementation issue, executable test, run URL and sanitized observations. Include fixture identity, initial and final positions, interim uncertainty, calls versus effects, review flags, trace, journal links, reservations, event and shipping counts. Record target and measured values separately.

| Result | Meaning |
|---|---|
| UNRUN | No execution for this revision |
| INCOMPLETE | Required evidence unavailable or required dependency skipped |
| FAIL | Observed contradiction, even if other observations are missing |
| PASS | All applicable expected observations proved for the stated scope |

Only PASS closes a mandatory row. Distinguish advisory targets from approved thresholds. Document inapplicable checks and their rationale before promotion. Scope changes follow governance. A failure of a financial invariant, access boundary, isolation or recovery identity stops promotion. Preserve evidence, isolate the affected fixture, open a reproducible issue and repeat the failing row plus adjacent recovery paths after correction.

The delivery owner records source and target revisions, results by T group and FC ID, limitations, outstanding issues and the next safe activation step. A maintainer reviews the evidence and records the decision in the phase tracker. A green build alone is insufficient.
