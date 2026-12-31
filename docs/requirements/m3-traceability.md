# M3 requirements traceability matrix

**Proposed · 28 December 2026 · [Reviewed main c19989e](https://github.com/mhnuk2007/finsim/tree/c19989e0f80db37c06e98d7987d7b00486335713)**

Use an FR or NFR to find its delivery gate, design section, decision topic and required proof. Use a case or FC row to find the requirements affected by a regression. The tables describe planned verification. They make no runtime pass claims.

## 1. Scope and revision control

The [current roadmap](../roadmap.md) retains disputes, reconciliation and replay. Expanded checkout depends on [consultation #450](https://github.com/mhnuk2007/finsim/issues/450). If deferred, document a transfer-based scope and explicitly defer merchant-only checks. A transfer test cannot establish store behaviour.

| Review input | Pinned source | Authority for this mapping |
|---|---|---|
| [SRS #451](https://github.com/mhnuk2007/finsim/pull/451) | [5ddca0e](https://github.com/mhnuk2007/finsim/blob/5ddca0e736cda2cb81ca0b80380ae3bbd1c848ec/docs/requirements/m3-application-sandbox.md) | Requirement IDs, T groups and cases A–F |
| [SDD #452](https://github.com/mhnuk2007/finsim/pull/452) | [029887a](https://github.com/mhnuk2007/finsim/blob/029887af96fcce0be2c0ff324722d6b7cbdb1a48/docs/design/m3-application-sandbox.md) | Numbered design sections and transaction boundaries |
| [Financial correctness matrix #455](https://github.com/mhnuk2007/finsim/pull/455) | [428b813](https://github.com/mhnuk2007/finsim/blob/428b813b58b63f1b7100c787a6e69604aa800224/docs/testing/financial-correctness-matrix.md) | Financial effects, inherited checks and FC evidence |
| [Transition plan #456](https://github.com/mhnuk2007/finsim/pull/456) | [c40c461](https://github.com/mhnuk2007/finsim/blob/c40c461a75321681de1bf0b624b927541b863f32/docs/architecture/transition-plan.md) | Activation sequence, rollback and promotion |
| [Test strategy #457](https://github.com/mhnuk2007/finsim/pull/457) | [458952c](https://github.com/mhnuk2007/finsim/blob/458952c528edcb4d61ece9fc8266fc96ff74e200/docs/testing/m3-test-strategy.md) | Execution methods, environments and result definitions |
| [Financial evidence #465](https://github.com/mhnuk2007/finsim/pull/465) | [264e693](https://github.com/mhnuk2007/finsim/blob/264e6930fbe4656ba727413e81b1df7ca569a52a/docs/testing/financial-evidence-report.md) | V1 report, artifact manifest, restart continuity, group rules and attempt selection |

Keep historical evidence tied to its original revision. On a source change, identify changed obligations, refresh affected links and rerun affected checks. Preserve retired IDs and record replacements. Never recycle an ID or carry a PASS across revisions without new verification.

## 2. Reading and updating a row

- **Phase** is the first accountable delivery gate. Later gates inherit earlier checks. **T** follows SRS §9. **SDD** numbers refer to the pinned design. **Decision** names are local lookup terms in section 3, not assigned ADR numbers.
- **Cases** identify reference experiments and relevant matrix rows. Some requirements need direct tests beyond those rows. For example, FC-011b alone cannot prove crash repair before event publication. Read the proof column together with the full SRS and test strategy.
- **Delivery record** defaults to **Unassigned** for every row below. No M3 implementation issue, merged implementation, executable M3 test or run is attributed without a verified link. Add a record in section 8 for each implementation slice. Related documents and existing engine tests are supporting references only.
- **Result** is UNRUN for this initial mapping. Each client, test branch and candidate revision needs its own evidence. Use section 8 for updates. The primary tables are the baseline and the linked execution records supply subsequent results.

## 3. Decision register

Existing decisions constrain proposed work. See [ADR 0001](../adr/0001-resolving-unknown-transfers.md) for recovery, [ADR 0004](../adr/0004-card-authorization-lifecycle.md) for holds and capture, [ADR 0005](../adr/0005-simulation-snapshot-reset-restore.md) for lifecycle isolation and [ADR 0006](../adr/0006-ledger-read-api.md) for ledger observations. An accepted design does not prove implementation.

| Decision | Design question to resolve or confirm | Review point |
|---|---|---|
| Boundary | Independent clients, module dependencies, scope and merchant access | 3A experiment, before 3B module changes |
| Identity | Scoped order, command equivalence, authorization and original engine binding | Before 3B |
| Repair | Durable admission, owner fencing, engine lookup, blocked recovery and completion | Before 3B, ADR 0001 and 0004 |
| Delivery | Transactional event publication, cursor order, pending receipts and local shipping decision | Before 3C |
| Lifecycle | Run pinning, stale generations, reset exclusion and recovery | Guard from first durable command, review before 3C, verify fully in 3E under ADR 0005 |
| Capacity | Logical return identity and shared reservation accounting | Before 3D |
| Matching | Independent sources, comparison windows, discrepancy history and audit evidence | Before 3D, consider ADR 0006 |
| Cases | Dispute admission, virtual deadlines, decisions and linked adjustments | Admission before 3D, decision policy before 3E |
| Replay | Manifest compatibility, normalization and first divergence | Before 3E |

Track proposed [ADR 0010](https://github.com/mhnuk2007/finsim/pull/459) and [ADR 0011](https://github.com/mhnuk2007/finsim/pull/460) under Identity, [ADR 0012](https://github.com/mhnuk2007/finsim/pull/461) under Boundary and Repair, and [ADR 0013](https://github.com/mhnuk2007/finsim/pull/464) under Delivery. Also track the open proposals indexed in [docs/README.md §5](../README.md#5-architecture-decision-records-accepted) for ADR 0015 (`#470`) under Capacity and ADR 0016 (`#471`) under Matching, including the cross-checked partial-refund restart decisions in [m3-test-strategy.md §4 G](../testing/m3-test-strategy.md#cross-checked-open-decisions). For T2 distinguish original-operation lookup and late arrival (CM-024) from claim ownership (CM-017–020) and the combined lifecycle interruption (CM-041). For T3 track stream ordering (EV-009–012), pending receipts (EV-033) and stale ownership (EV-035). For T4 track logical refund equivalence and conflict (RF-013–024), post-lock claim aggregation and uncertain reservation retention (RF-025–060), duplicate/missed refund inbox delivery (RF-073–082) and read-only return matching with pending admission fences (SR-077–088). Check identifiers point to obligations, not results.

Link accepted decisions as they land. Apply [contribution rules](../../CONTRIBUTING.md#when-you-need-an-adr) and [governance](../../GOVERNANCE.md), including the public ADR comment period. These topics may share an ADR.

## 4. Functional requirements

| ID | Obligation | Phase | T | SDD § | Decision | Cases and FC rows | Required proof | Result |
|---|---|---|---|---|---|---|---|---|
| FR-01 | Fixture readiness | 3A | T1 | 3–4 | Boundary | A, F | Start two banks with a funded alias and permitted destination. Remove one capability and verify a diagnostic before any dispatch. | UNRUN |
| FR-02 | Client parity | 3A | T1 | 3, 11 | Boundary | A, B, F · FC-011a, FC-011b, FC-024 | Attach separate Spring Boot and Python HTTP traces, the client orchestration differences and a list of simulated steps. Repeat against the merchant API. | UNRUN |
| FR-03 | Adapter independence | 3A | T1 | 3 | Boundary | A, F | Substitute an independent deterministic adapter between orders. Compare order logic and prove no provider switch during uncertainty. | UNRUN |
| FR-04 | Intent creation | 3B | T2 | 4–6 | Identity | FC-022 | Show one scoped order identity and server-selected destination. Reject unauthorized targets, invalid aliases, unsupported currency and non-positive amounts before effects. | UNRUN |
| FR-05 | Command identity | 3B | T2 | 5–7 | Identity | FC-007a, FC-007b, FC-008, FC-022 | Compare receipts under equivalent and conflicting reuse. Check current GET separately. Repeat per mutation, scope and target. | UNRUN |
| FR-06 | Durable attempt | 3B | T2 | 5, 7 | Identity, Repair | F · FC-022, FC-024 | Stop after admission. Race confirmation keys. Show the binding predates dispatch and only one active attempt exists. | UNRUN |
| FR-07 | Lost engine ID | 3B | T2 | 7 | Identity, Repair | FC-022 | Interrupt before ID return. Recover the verified original binding or retain a blocked case with run, order, attempt, last step, missing evidence and lookup procedure. Never match by amount alone. | UNRUN |
| FR-08 | Original resolution | 3B | T2 | 7, 11 | Repair | A, F · FC-005a, FC-006a, FC-024 and supplemental FC-025a, FC-025b, FC-025c | For F keep UNKNOWN / REVERSE_DEBIT across worker restart and changed keys. Check both resolutions, current authorization and zero reserved before retry eligibility. Stale receipts cannot regress state. | UNRUN |
| FR-09 | Collection and cancellation | 3C | T3 | 6–7, 11 | Identity, Repair | A, F · FC-011a, FC-024 | Force both cancellation race orders. Verify one full capture or safe cancellation, release of eligible holds and blocked review on unexpected partial capture. | UNRUN |
| FR-10 | Payment inspection | 3C | T3 | 6–7 | Identity | A, F · FC-011a, FC-024 | Compare pending, uncertain, rejected and paid responses with independent references, order, scope, exact amounts, recovery flag and authorized evidence links. | UNRUN |
| FR-11 | Transition repair | 3C | T3 | 7–8 | Repair, Delivery | B · FC-011b | Kill after engine commit and before commerce completion. Inspect one repaired collection and one logical event per transition without redispatch. | UNRUN |
| FR-12 | Scoped inbox | 3C | T3 | 6, 8 | Delivery, Lifecycle | B · FC-011c, FC-023 | Race event commits. Check stable IDs, versions, resume, invalid and expired cursors, inventory rescan and concurrent events above the high-water mark. | UNRUN |
| FR-13 | Fulfilment safety | 3C | T3 | 8, 11 | Delivery | B, F · FC-011b, FC-011c, FC-011d, FC-024 | Inspect missing, duplicate and reordered deliveries, pending receipts after restart and delayed v5 after PAID v4. Verify one eligible decision, zero for F and separate receiver evidence before resubmission. | UNRUN |
| FR-14 | Refund identity | 3D | T4 | 5–6, 9 | Capacity | C, [G](../testing/m3-test-strategy.md#g-partial-refund-recovery-after-lost-acknowledgement-and-merchant-restart) · FC-013, [FC-027](../testing/financial-correctness-matrix.md#scenario-g--partial-refund-recovery-after-lost-acknowledgement-and-merchant-restart) | Inspect full and partial returns, including USD 40 against the separate USD 100 fixture across lost acknowledgement and dual merchant restarts. Preserve original collection and recover one refund identity across original and equivalent new keys for the scoped businessRef, reject changed amounts without mutation and link exact money, outcome and transfer. | UNRUN |
| FR-15 | Capacity protection | 3D | T4 | 5, 9 | Capacity | C, D, [G](../testing/m3-test-strategy.md#g-partial-refund-recovery-after-lost-acknowledgement-and-merchant-restart) · FC-012, FC-013, FC-014a, [FC-027](../testing/financial-correctness-matrix.md#scenario-g--partial-refund-recovery-after-lost-acknowledgement-and-merchant-restart) | Race both winners, retain uncertain capacity across lost replies, unavailable/conflicting evidence and restarts, and verify safe release. Refuse competing USD 61 against USD 60 remaining without reservation or movement, count reservation-to-settled conversion once, converge across retry/inbox-delivery races (`G1`–`G3`) and test equivalent new-key retry, changed payload conflict, distinct equal returns and earlier dispute reservations. | UNRUN |
| FR-16 | Statement intake | 3D | T4 | 9 | Matching | E · FC-021 | Check versioned JSON fields, identity, direction, precision and booking window. A malformed row reports its position and admits zero rows. CSV is deferred. | UNRUN |
| FR-17 | Independent matching | 3D | T4 | 9 | Matching | E · FC-021 | Retain source rows and candidates. Demonstrate match, duplicate, conflict, ambiguity and missing on either side. Reimport leaves results and money unchanged. | UNRUN |
| FR-18 | Reviewer history | 3D | T4 | 9 | Matching | E · FC-021 | Keep unresolved cases discoverable. Append reviewer, evidence, reason and outcome. Compare original rows, postings and balances before and after review. | UNRUN |
| FR-19 | Dispute admission | 3D | T5 | 9 | Capacity, Cases | D · FC-014a | Record reason, evidence, deadline and amount. Reject duplicate and excessive claims. Reserve without moving funds. Repeat with refund admitted first. | UNRUN |
| FR-20 | Deadline and decision | 3E | T5 | 9 | Cases | D · FC-014b | Exercise response, representment, escalation and arbitration. Record actor, rule and ordered actions before, exactly at and after deadline. Restart overdue timer without a duplicate decision. | UNRUN |
| FR-21 | Linked adjustment | 3E | T5 | 9 | Cases, Capacity | D · FC-014a | Repeat award under same and different keys. Separate award from proven posting. Retain uncertain reservation, release rejection and correct via a new linked entry. | UNRUN |
| FR-22 | Recording | 3E | T6 | 10 | Replay | FC-023 | Inspect sanitized manifest, fixture and rule versions, seed, clock changes, commands, faults, observed outcomes, causal order and reproduction instructions. | UNRUN |
| FR-23 | Replay comparison | 3E | T6 | 10–11 | Replay | A–F · FC-023 | Rebuild independent fixtures. Compare normalized effects, deltas, journals, event links, cases and fulfilment counts. Inject one divergence and retain first mismatch diagnostics. | UNRUN |
| FR-24 | Lifecycle isolation | 3E | T6 | 7–8, 10 | Lifecycle | FC-015a, FC-015b, FC-023 | Reject unsafe reset and restore. Verify pinned run, stale cursor denial, delivery quarantine and no financial dispatch during FAILED_RESTORE. | UNRUN |

## 5. Non-functional requirements

Use the T groups to locate delivery phases in section 6. Collect evidence as soon as a capability exists. In particular, measure the performance baseline after 3A even though T6 assesses the final result.

| ID | Quality | T groups | SDD § | Decision | Required proof | Result |
|---|---|---|---|---|---|---|
| NFR-01 | Correctness | T2, T3, T4, T5 | 5, 7–9 | Repair, Capacity | See §7 for supplemental FC-025a, FC-025b, FC-025c and FC-026. Recompute account deltas and balanced journals per currency. Compare applied counts independently. Require zero duplicate effects or decisions and exact decimal round trips. | UNRUN |
| NFR-02 | Recovery | T2, T3 | 7–8 | Repair, Delivery | See §7 for recovery progress and route isolation. Record interruptions before dispatch, after participant action, engine commit and store commit. Verify safe restart or durable diagnostic block. Include FC-022 and FC-024. | UNRUN |
| NFR-03 | Repeatability | T6 | 10 | Replay | Three fresh executions of each reference case. Compare relationship-preserving normalized output and first divergence under FC-023. | UNRUN |
| NFR-04 | Isolation | T6 | 4, 10 | Lifecycle | Two parallel jobs reuse keys and orders without shared clock, faults, cursors, events or financial state. Repeat stale delivery after reset. | UNRUN |
| NFR-05 | Data and access | T2, T3, T5, T6 | 4, 9–10 | Boundary, Lifecycle | M3B/T2: merchant ownership, command/resource scope, operator separation and original-run isolation before enabling merchant operations. M3C/T3: event delivery and cursor ownership. T5/T6: inherit and extend with synthetic-only data, redacted exports and wall-time credential validity independent of virtual time. | UNRUN |
| NFR-06 | Compatibility | T1 | 2–4, 6 | Boundary | Run Java and Python without mandatory SDK, old platform clients, mandatory participant operations, optional ATM, OpenAPI and architecture checks. | UNRUN |
| NFR-07 | Performance | T6 | 12 | Repair, Delivery | Include §7 contention and progress measurements. Baseline after 3A. Agree budgets before evaluation. Publish hardware, volume, concurrency, throughput, p50/p95/p99, errors and recovery backlog under comparable loads. | UNRUN |
| NFR-08 | Usability | T1 | 4, 12 | Boundary | Observe at least three first-time users. Target median at most 15 minutes from installed prerequisites to verified payment. Report downloads, assistance and failures separately. | UNRUN |
| NFR-09 | Operability | T2, T4, T6 | 6–10, 12 | Repair, Matching | Reconstruct order, intent, attempt, transfer, legs, journal, event and fulfilment. Identify unavailable observations and retain recovery diagnostics. | UNRUN |
| NFR-10 | Accessibility | T1 | 12 | Boundary | Record keyboard completion, visible focus and understandable status changes independent of colour for each reference UI. Include browser and assistive technology. | UNRUN |

## 6. Reverse lookup by delivery gate

| Gate | Group and functional range | Test strategy sections | Exit evidence |
|---|---|---|---|
| 3A | T1 · FR-01–03 | §§2–4, 6 | A, B and F with both clients over existing APIs. Mark harness-only steps and record adapter and onboarding results |
| 3B | T2 · FR-04–08 | §§3–7 | FC-022 and FC-024. Durable identity, interruption, explicit block when proof is unavailable, and M3B access control (NFR-05: merchant ownership, command/resource scope, operator separation, original-run isolation) |
| 3C | T3 · FR-09–13 | §§3–7 | FC-011a, FC-011b, FC-011c, FC-011d and FC-024. Event repair, cursor boundaries, eligible versus blocked shipment, and M3C event/cursor ownership checks (NFR-05) |
| 3D | T4 · FR-14–18 and T5 · FR-19 | §§3–5 | FC-012, FC-013, [FC-027](../testing/financial-correctness-matrix.md#scenario-g--partial-refund-recovery-after-lost-acknowledgement-and-merchant-restart), FC-021 and admission portion of FC-014a. Capacity, partial-refund restart recovery and independent matching |
| 3E | T5 · FR-20–21 and T6 · FR-22–24 | §§3–7 | Complete FC-014a, FC-014b and FC-023. Award once, reproduce evidence, detect divergence and fence lifecycle changes |

For 3B/T2 use the proposed supplemental regressions in §7 to examine FR-08 and correctness before expanding automatic capture. Link actual termination evidence for the declared 3B recovery process separately from 3E/T6 recorded replay. At 3C/T3 require store-side proof of restart after receipt and checkpoint commit with no redelivery. Do not close these branches with a paused thread or a fresh simulation.

Apply strategy §§8–9 and transition plan §§4–8 across phases. Attach clean installation, populated upgrade, old client compatibility, disabled-writer startup and rollback evidence to the phase tracker. Reverting a binary cannot undo a participant effect. Exercise recovery after an uncertain reversal, refund replay and store checkpoint restart. Until safe coordination is proven, prohibit reset and restore on active commerce fixtures.

### Case-specific review checks

| Case | Follow these links across requirements | Decisive observation |
|---|---|---|
| A · Lost credit reply | FR-06–11, FR-13 | Confirmed debit alone leaves UNKNOWN, 50 held and zero fulfilments. Both legs proven yield one capture and one eligible decision |
| B · Missing notification | FR-10–13 | One logical event across repeated delivery. Restart after checkpoint without redelivery. If refund v5 follows observed PAID v4, evaluate queued, uncertain and dispatched shipping separately |
| C · Refund identity | FR-14–15 | A 15 return against 50 leaves 35. Same reference with new key cannot move another 15. Distinct equal returns leave 20. Race 25 and 20 separately against 35 |
| D · Dispute overlap | FR-15, FR-19–21 | Contest 20 of 50, reject return 35, refund 30 and award 20 once. Rejection instead leaves 20 capacity. Deadline equality is late under the proposed rule |
| E · Statement | FR-16–18 | Preserve independent evidence for all six classifications. Missing source access is incomplete. Malformed import accepts zero rows |
| F · Lost reversal reply | FR-02, FR-06–09, FR-13 | Follow the compensation chain below. A successful reversal still means an unsuccessful checkout |
| [G · Partial refund restart](../testing/m3-test-strategy.md#g-partial-refund-recovery-after-lost-acknowledgement-and-merchant-restart) | FR-12–15, FR-17 | Separate applied or reserved USD 40 return state from unconfirmed store knowledge on the USD 100 fixture ([FC-027](../testing/financial-correctness-matrix.md#scenario-g--partial-refund-recovery-after-lost-acknowledgement-and-merchant-restart)). Refuse competing USD 61 with zero effect; converge across `K1`/`K2`/`K3`, retry vs delayed/duplicate inbox races (`G1`–`G3`), unavailable/conflicting evidence and a second restart to one USD 40 refund, USD 60 capacity and matched reconciliation |

### Worked trace for FC-024

Follow ADR 0001 and FC-005a into SRS §7 F, SDD §§7 and 11 F, transition plan §7 and test strategy §4 F. Link the actual issue and executable tests once available.

1. **3A** — Record distinct Spring Boot and Python evidence. Start at USD 100/20, hold 50, debit the buyer, reject the merchant credit and lose the applied reversal reply. Participants return to 100/20.
2. **3B** — Keep status unavailable across recovery worker restart. Preserve UNKNOWN / REVERSE_DEBIT and the 50 reservation. Retry the order with the same and a different key. Neither may create replacement work. Quarantine if the original run cannot be recovered.
3. **3C** — Restore lookup and resolve twice. Both results are REJECTED. Prove one applied debit, one reversal, zero merchant credits, zero successful capture journals, no collection, decision or shipping job and zero net movement per account. Verify release of any eligible remaining hold before another attempt.

Record each gate separately. A 3A harness run cannot close 3B or 3C.

## 7. Inherited regression coverage

Use matrix §§2–3 and its §6 source index. The following are dependencies on baseline behaviour, not additional M3 deliverables. The matrix's USD 100 transfer from 1,000/500 is separate from checkout fixtures. Attach actual baseline results to the candidate.

| Matrix branches | Downstream requirement or release risk | Suite codes from #455 |
|---|---|---|
| FC-001, FC-002a, FC-002b, FC-003a, FC-003b | FR-02, FR-08–10. Distinguish before-processing faults and lost replies | W, B, L |
| FC-004, FC-005a, FC-005b, FC-006a, FC-006b | FR-06–09. Reversal proof, manual review and simultaneous recovery | W, B |
| FC-007a, FC-007b, FC-008 | FR-05–07. Replay, competing initial commands and operation conflicts | W, S plus simultaneous first-admission evidence |
| FC-009a, FC-009b, FC-009c, FC-010a, FC-010b | FR-08–11. Deferred expiry, protected funds, interrupted settlement and stale owners | H, P, S plus independent process-restart evidence |
| FC-015a, FC-015b | FR-24, NFR-04. Generation isolation and failed restoration | R, M, L |
| FC-016, FC-017 | FR-10, FR-14–18, NFR-01. Immutable journals and per-currency projection equivalence | L, M |
| FC-018, FC-019 | NFR-06. ATM dispense and compensation remain compatible | A |
| FC-020 | FR-04, FR-14, NFR-01. Reject excess precision before effects | W plus raw 1.0000000000000001 probe across clients |

### Supplemental paired-transfer evidence

Use matrix §3 and strategy §§2, 3 and 5. These proposed extensions supplement the 25 inherited M2 branches and 13 M3 branches, giving 42 distinct checks across 27 families. They do not change the exit list in transition plan §3. The table separates lower-level regression support from full requirement coverage. No new FR or T group is introduced.

| FC ID | Report caseId / branch | Applies to | Proof to link | Result |
|---|---|---|---|---|
| FC-025a | FC-025 / a | FR-08 · T2 · NFR-01/02 | Original A leg applies once despite duplicate recovery. Show A blocked, independent B committed, then barrier released and A completed | UNRUN |
| FC-025b | FC-025 / b | FR-08 · T2 · NFR-01/02 | Same institution, disjoint accounts. Prove B commits before A resumes. Link scoped faults, lock ownership and both account histories | UNRUN |
| FC-025c | FC-025 / c | FR-08 · T2 · NFR-01/02 | Healthy route B completes during A's outage. Preserve UNKNOWN / RETRY_CREDIT through exhaustion and recover once on restored lookup. Separate any checkout hold variant | UNRUN |
| FC-026 | FC-026 / shared-account | NFR-01 · T2 | Compare USD 70 against concurrent 50/30 requests. Require one winner, one definitive rejection and one settlement. Link both forced schedules and the free race with exact balances | UNRUN |

Link NFR-07 measurements separately under T6. These same-run cases do not satisfy NFR-04 cross-run isolation. Do not double-count CM-017–020, CM-024 or CM-041 as additional FC rows.

For FC-026 freeze `SHARED_ACCOUNT_SINGLE_WINNER` revision 1 and its ordered input IDs from #465 §6. Link the workflow artifact's raw outcomes, debit identity, currency and balances to the predicate evaluation. Require matching recipient credits and postings from separate checks. Only A with 20 remaining or B with 40 remaining is legal. All scalar comparisons passing cannot override a failed joint rule.

## 8. Implementation and evidence register

**Initial register — no M3 execution claims.** Copy the following record into the implementation issue for each independently verifiable slice. Add a link beside the affected matrix row or in an appended register keyed by requirement ID. Reuse a record across IDs only when it identifies the proof for each one.

```text
Requirement IDs / phase / T group / case / FC branch:
Accepted ADR and section or rationale if inapplicable:
Implementation issue / PR / merged revision / owner:
Executable suite and method or manual procedure:
Candidate and test revisions / client / caseId / branch / profile revision:
Trusted definition and fixture refs / seed / original run / generation:
System under test / component versions / process and store groups / roles:
Objective / interruption target and barrier / recovery mode / topology:
Report URL and immutable revision / schemaVersion / purpose:
Execution ID / attempt number / prior execution ID / workflow and diagnostics:
Manifest artifact IDs and revisions / authorized sources / checkpoint and check IDs:
Evaluator ID, version and ruleset / predicate revision and raw observations:
Attempt verdict / selected execution ID / selection policy and rationale:
First failure and investigation / maintainer disposition / release decision:
Expected result / actual observations / missing evidence:
CI job or manual report / sanitized artifact links:
Result / reviewer / date / regression issue / retest:
```

For financial cases attach the matrix §5 record with participant applications versus deliveries, interim uncertainty, signed account changes, postings, holds, event versions and store decisions. For manual checks attach reproducible steps and observed results. Keep secrets out of evidence.

### Resolving a financial record

1. Enumerate required candidate, definition, fixture, case, branch, client and topology combinations before running. Map each to the specific assertions, sources and interruption objective. For the four ADR 0001 cases, keep stubs separate. The 16 directed rotation runs are inside the 48 cross-language runs. An optional 16 same-language runs bring the total to 64. Count restart and checkout variants separately. These proposed schedules do not impose a mandatory full-matrix CI job.
2. Use one immutable [v1 report and schema](https://github.com/mhnuk2007/finsim/tree/264e6930fbe4656ba727413e81b1df7ca569a52a/contract/testing) per executed attempt. Missing executions remain UNRUN without invented attempt data. Exclude ILLUSTRATIVE reports, including the FC-024 subset. Only EXECUTION_EVIDENCE may support an execution claim. Preserve exact numeric tokens and reject duplicate keys, invalid structure, substituted expectations or unresolved identities outside the verdict set.
3. Resolve observation and proof references through the manifest. Verify origin, component role, observation boundary and immutable artifact revision. Recompute typed comparisons and predicates under the trusted plan. Withhold unsupported claims. A declared but unavailable artifact is missing proof. An invalid reference is invalid input. A proven contradiction outranks missing evidence.
4. For FC-024 link supervisor exit and startup markers, original scope, store and operation continuity, and each protected record's recordPresent FLAG. A confirmed lost record fails. An unavailable reading is incomplete. Reference raw retry effects under both command keys, both resolution responses, hold release and zero collection, PAID events, decisions and jobs. Verify each required client and phase separately.
5. Keep numbered attempts with unique IDs and consecutive predecessor links. Reject cycles and mixed candidate histories. Select one eligible execution per required combination using the recorded policy. Never combine favourable observations across attempts or silently discard a failure. A disputed selection blocks aggregation.
6. For a valid nonempty selection, any FAIL yields FAIL, all UNRUN yields UNRUN and all PASS yields PASS. Every other mixture is INCOMPLETE. Empty or invalid selections cannot pass. Track the selected result separately from promotion. Require explicit investigation and disposition of earlier failures even after a successful rerun.

| Result | Rule |
|---|---|
| UNRUN | No execution for the candidate revision |
| INCOMPLETE | Execution lacks a required observation or dependency, including a skipped mandatory check |
| FAIL | An observed contradiction takes precedence over missing evidence |
| PASS | Every applicable observation is proved within the stated scope |

Only PASS satisfies a required check. A group stays open if any mandatory branch or client lacks a pass. Keep the first failure when retrying, link its resolution and rerun related recovery paths. Distinguish advisory targets from required thresholds. Document scope exclusions with rationale through governance. A maintainer reviews evidence before recording the next safe activation step.

### Maintenance checklist

- On a requirement change, update its row, decision topic, T group, reverse lookup and affected tests in the same review.
- When implementation starts, link the issue and owner. On merge, pin the implementation and exact test revision. Keep proposed scenarios distinct from available suites.
- Before promotion, check for missing IDs, stale links, unowned failures and rows supported only by mocks or a different client. Record an explicit disposition for each gap.
- After release, retain the revision-specific record. Reopen affected coverage on behavioural changes, even if the requirement wording is unchanged.
