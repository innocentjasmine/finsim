# Financial correctness regression matrix

**Version 1.1 · Proposed M2 baseline and M3 extensions · 28 December 2026**

[Reviewed source c19989e](https://github.com/mhnuk2007/finsim/tree/c19989e0f80db37c06e98d7987d7b00486335713) · [Roadmap](../roadmap.md) · [Consultation #450](https://github.com/mhnuk2007/finsim/issues/450) · [ADR 0001](../adr/0001-resolving-unknown-transfers.md) · [Ledger](../architecture/ledger.md) · [Authorizations](../architecture/authorizations.md) · [Simulation lifecycle](../architecture/simulation-lifecycle.md)

Use this matrix to answer three questions after a fault. Which financial effects actually happened? What does the platform know? What may safely happen next?

This is a versioned set of expected outcomes and source references. It contains no execution results. The proposed M2 exit criterion is to record evidence for every baseline row, carry it forward through later milestones and expose gaps. M3 cases depend on [SRS #451](https://github.com/mhnuk2007/finsim/pull/451), [SDD #452](https://github.com/mhnuk2007/finsim/pull/452) and the roadmap decision. They do not assert released checkout support or change the current roadmap.

## 1. Verification rules

- **Source coverage** uses suite codes from section 6. A code points to a relevant test. Check each required observation separately. **Gap** identifies an assertion or integration exercise still to demonstrate. **Proposed** marks a future scenario.
- **Execution status** starts as UNRUN for each revision. Record per-revision executions using the register in `docs/requirements/m3-traceability.md` §8 (fixture, revision, participant, test method, CI evidence, and independent financial observations). PASS requires every applicable observation with linked evidence. FAIL means at least one observed contradiction. INCOMPLETE means a run lacks required evidence, including a skipped dependency. Record failures even when other observations are missing. Only PASS satisfies a row. Prioritize **FC-007b**, **FC-010a**, and **FC-020** for the initial M2 evidence backlog.
- Start each case from a fresh fixture. Record run, seed, virtual time, opening balances, currency, participant configuration and injected fault stage. Capture observations before dispatch, at uncertainty, after resolution and after repeat requests. Use deterministic barriers for races and restarts.
- Count applied effects by original operation and leg identity separately from delivery attempts. Capture participant status, effect counts and balances independently from platform state, pending action, review flag, trace, journals and reservations. A mocked response demonstrates orchestration only. Missing participant observations remain incomplete.
- Compare exact decimals per currency. For every posted journal total debits equal total credits. Recompute affected account deltas from postings and compare projections. Exclude opening entries from operation counts. A balanced duplicate or a posting to the wrong account still fails.
- Preserve history. A correction has its own identity and a link to its source. Follow the original transfer through resolution. Never infer failure from a timeout or authorize a replacement from a balance alone.
- For all rows, record trace stages and stable references in causal order where exposed. For ledger-only or validation cases use database or rejection evidence and explain why a transfer trace is inapplicable. Repeating a terminal command or resolution must leave applied effects, journals and holds unchanged.

## 2. M2 baseline — transfer recovery

Use the [shared four-case fixture](../../contract/fixtures/adr0001-unknown-recovery-cases.json) version 1 for FC-002 and FC-003. Each case sends USD 100 from bank-a ACC-1 (1,000) to bank-b ACC-2 (500). The balance pairs below are independent participant observations. D/C/R counts mean applied source debits, destination credits and source reversals. No authorization hold is involved.

For a completed ordinary transfer require one settlement effect with platform deltas −100/+100. For rejection require no successful settlement and zero final net movement after any required compensation. During uncertainty inspect actual journals separately. A remote effect can precede local posting.

| ID and fixture case | Immediately after fault | Recovery and expected trace | Final balances and D/C/R | Source |
|---|---|---|---|---|
| FC-001 Normal transfer | Both legs completed | DEBIT then CREDIT, COMPLETED. Inspect trace and repeat original key | 900/600, 1/1/0 | W, L |
| FC-002a debit_before_processing | UNKNOWN / NONE, 1,000/500 | Source reports 404 for original debit. REJECTED with FINSIM_TIMEOUT. No credit | 1,000/500, 0/0/0 | B, W |
| FC-002b debit_response_lost_after_processing | UNKNOWN / NONE, 900/500 | Debit complete, credit absent. Send original credit identity once. COMPLETED | 900/600, 1/1/0 | B, W |
| FC-003a credit_before_processing | UNKNOWN / RETRY_CREDIT, 900/500 | Debit complete, credit 404. Retry only original credit with same key. COMPLETED | 900/600, 1/1/0 | B, W |
| FC-003b credit_response_lost_after_processing | UNKNOWN / RETRY_CREDIT, 900/600 | Both complete. Resolve without resending either leg. COMPLETED | 900/600, 1/1/0 | B, W |
| FC-004 Definitive credit rejection | Debit applied, destination refuses credit | Reverse debit using original ID suffixed with `-rev`. After confirmed reversal, REJECTED with destination reason | 1,000/500, 1/0/1 | B, W |
| FC-005a Reversal applied, reply lost | UNKNOWN / REVERSE_DEBIT, 1,000/500 | Query reversal identity. Inconclusive stays UNKNOWN. On proof of completion, REJECTED. Never retry destination credit | 1,000/500, 1/0/1 | B, W |
| FC-005b Reversal refused | UNKNOWN / REVERSE_DEBIT | Set needsManualReview. Preserve original debit and investigate. Never claim recovery | 900/500, 1/0/0 while blocked | W |
| FC-006a Inconclusive status | Debit or credit query unavailable, or credit ACCEPTED | Keep UNKNOWN and corresponding pending action. Repeated resolution without decisive evidence sends no new financial leg | Same as pre-query observation | B, W |
| FC-006b Competing resolvers | Two resolvers target the same uncertain transfer | Serialize recovery. After both legs are proven, repeat resolve and current-state reads | 900/600, 1/1/0 for successful branch | W, B |

A participant's authoritative missing-leg result is distinct from an unavailable status service. Apply ADR 0001 only to the matching leg and state. For a pending reversal reported absent, retry only the original reversal identity. While unresolved, a blocked transfer retry must not dispatch a new payment.

## 3. M2 baseline — identity, accounting and lifecycle

Each row inherits section 1. Use the named suite fixture where amounts differ from section 2. Record the actual fixture values. Zero additional effects means zero additional participant applications, postings and hold changes.

| ID | Setup and stimulus | Required observations and recovery | Source or gap |
|---|---|---|---|
| FC-007a | Replay a completed identical transfer in one run | Same transfer identity, HTTP 200 replay, zero additional effects | W |
| FC-007b | Release two identical initial POSTs with the same key together (valid, funded, no injected fault) | Positive progress required (rejecting both fails): exactly one durable transfer, one completed payment, one applied debit, one applied credit, one balanced journal, and a subsequent replay returning the original transfer ID with zero extra effects | Gap — W replay and S claim tests alone cannot prove simultaneous initial admission |
| FC-008 | Reuse key with changed amount or ATM operation | HTTP 409, original payload and effects preserved. Invalid or missing key rejected before dispatch | W, A |
| FC-009a | Hold 200, start non-final capture 80, advance past expiry during capture | Keep 200 reserved while unresolved. Resolve twice. One HOLD_CAPTURE for 80, expire unused 120, reserved zero. Replay original command and inspect current authorization separately | H |
| FC-009b | Reserve funds, attempt an ordinary debit against the held amount | Reject an unaffordable debit. Preserve hold and posted balance. Void or expire eligible unused funds once | P, H |
| FC-009c | Destination rejects capture after source debit | Verify reversal, no successful capture posting and original hold preserved until eligible release | H |
| FC-010a | Interrupt after remote credit or during local finalization | Recover original participant identities, fence stale owner, one capture journal and no second applied debit or credit | H. Gap — independently observe effects across a full process kill |
| FC-010b | Leave stale IN_PROGRESS after settlement journal, race recovery | Healthy owner cannot be reclaimed. One claimant wins stale work. Existing journal is not posted again | S |
| FC-015a | Snapshot, restore or reset, then reuse a key in a new run | Verify pinned run, restored balances, reservations and deterministic fault outcomes. Original run stays auditable. New run identity is independent | R, M, L |
| FC-015b | Corrupt checksum, foreign boot or failed restore | Reject incompatible snapshot. Distinguish pre-commit abort from post-commit FAILED_RESTORE. Block financial work in failed state until reset recovery | R |
| FC-016 | Attempt unbalanced, cross-currency or destructive journal writes | Invalid writes leave no committed changes. Check Java and PostgreSQL enforcement separately. Valid multi-currency entries balance within each currency | L |
| FC-017 | Run seeded transfers and compare projections with journal replay | Exact per-account and per-currency equivalence, conserved totals and no mutation of original entries | L, M |
| FC-018 | Request ATM 200, confirm 80 dispensed | One debit 200, one compensating credit 120, net customer debit 80. Verify dispense and compensation stages. Replay sends no additional withdrawal | A |
| FC-019 | Lose dispense reply or compensation reply | QUERY_DISPENSE must not redispatch cash. Confirm actual dispense before compensation. For COMPENSATE_UNFULFILLED recover original credit. Escalate conflicting evidence | A |
| FC-020 | Submit invalid currency, malformed money or unsupported precision | Reject invalid request before financial effects. Include 1.0000000000000001 as a precision probe. No silent normalization | W for validation. Gap — demonstrate exact probe across clients |

### Paired transfers and shared funds

These four proposed extensions use fresh synthetic **transfer** fixtures, independent of the USD 50 checkout in section 4. They supplement the M2 regression families enumerated in [transition plan #456](https://github.com/mhnuk2007/finsim/pull/456) §3. Track them separately as UNRUN pending adoption. Reuse their evidence in M3 only for the same tested topology and guarantee.

For FC-025a–c use two transfers A and B in one run, separate keys, leg IDs and account pairs. Give each sender USD 100 and each recipient USD 20. Send 50 on A and 30 on B, without fees or overdraft. Lose A's credit reply after application. Stop A at a witnessed recovery barrier before it can confirm the credit. Submit two resolution requests for A and wait for the first blocked observation before starting B. Gate every path that can return A's credit status, including duplicate lookups. Keep the fault specific to A. Let the driver open the barrier only after B commits or a predeclared safety timeout expires.

| ID | Setup and stimulus | Required observations and recovery | Source or gap |
|---|---|---|---|
| FC-025a | Use independent routes. Hold A's status response while B runs | Prove B commits before release, ending 70/50. Release A, resolve the original to COMPLETED and verify 50/70. Per transfer require D/C/R 1/1/0 and one settlement, unchanged after repeated resolution and original-key replay | Proposed · independent progress |
| FC-025b | Repeat with disjoint accounts at the same healthy institution. Pause only A's response outside shared fixture locks | Require the same causal order and outcomes as FC-025a. Check each account separately and show that B progresses without waiting for A's recovery. Capture shared connection and lock evidence | Proposed · account isolation |
| FC-025c | Make A's credit status unavailable on a separate route. Keep B healthy and finish B while A remains unresolved | B completes once at 70/50. A's participant balances may already be 50/70. Preserve UNKNOWN, RETRY_CREDIT and the original binding through bounded retries. No replacement, inferred rejection or speculative reversal. Restore lookup and prove one original completion with D/C/R 1/1/0 | Proposed · route isolation |
| FC-026 | Race two distinct healthy transfers from **one** USD 70 account, A for 50 and B for 30. Start both recipients at 20. No fees, overdraft, other writes or injected faults | Allow serialization. Exactly one completes, the other is definitively rejected. Require the joint result below, no overdraft, orphan hold, extra posting or deadlock, and unchanged counts after replay of both keys | Proposed · shared-account contention |

For FC-025c, break observation at the engine boundary while retaining an independent test probe, or mark missing evidence INCOMPLETE. There is no card hold in these ordinary transfers. For a separately identified checkout variant, verify protection of any unresolved reservation through retry exhaustion and proof before release. Keep FC-024's reversal and hold assertions separate.

For FC-026 freeze both legal tuples before execution. In order (winner, source close, A recipient close, B recipient close), allow only (A, 20, 70, 20) or (B, 40, 20, 50), USD. Require one original debit and matching credit on the winner, zero applied effects on the loser, zero reversals and exactly one matching settlement. Verify participant effects and platform deltas by account and operation. Both requests failing, or A winning with 40 remaining, fails even if totals balance. Apply §6 of the proposed [financial evidence report v1, #465](https://github.com/mhnuk2007/finsim/blob/264e6930fbe4656ba727413e81b1df7ca569a52a/docs/testing/financial-evidence-report.md) with `SHARED_ACCOUNT_SINGLE_WINNER` revision 1 and independent recipient and journal checks.

These cases exercise distinct operations. Keep FC-007b for simultaneous admission of one command. For commerce stale ownership and delayed requests after an absent lookup, reuse [ADR 0012](https://github.com/mhnuk2007/finsim/pull/461) CM-017–020, CM-024 and CM-041 with [ADR 0010](https://github.com/mhnuk2007/finsim/pull/459) §4. A coordinated pause does not prove process death.

## 4. Proposed M3 extensions

Use fresh USD 100 buyer and USD 20 merchant fixtures with no fees. Collect 50 unless stated (`FC-027` uses a separately labelled USD 100 collection fixture opening at 200/50 so the USD 50 examples remain reproducible). A confirmed USD 50 collection leaves 50/70 and no remaining hold. Verify both Spring Boot and Python integrations, with separate store evidence for fulfilment. Label harness-generated notifications. These rows are proposed and do not count toward the M2 baseline.

| ID | SRS or design link | Fault and expected result |
|---|---|---|
| FC-011a | A, FR-06–10 | Credit reply lost. Confirmed debit with inconclusive credit keeps UNKNOWN, 50 held and zero fulfilments. Once both legs are proven, one capture journal and one fulfilment after repeated resolution |
| FC-011b | B, FR-11–13 | Drop success notification. Inspect payment, deliver the same event ID twice and an older version last. One decision, one shipping reference, no second collection |
| FC-011c | FR-12–13 | Crash after pending receipt and checkpoint commit. Restart without redelivery. Discover work independently. One receipt, decision and shipping job even after duplicate delivery |
| FC-011d | SDD §8 | Pause after reading PAID v4. Commit full refund or dispute v5 and delay notification. Resume before delivery. Apply last-observation policy. Block if already known, cancel queued shipping where possible, investigate uncertain dispatch and review shipped orders |
| FC-012 | C, FR-15 | Post refund 15, race 25 and 20 against capacity 35. Only one can reserve. If 25 wins and reply is lost, retain reservation and capacity 10. Definitive failure restores 35 |
| FC-013 | C, FR-14–15 | Retry refund 15 with same businessRef and new command key. One return, balances 65/55, capacity 35. Changed amount conflicts. Two distinct legitimate 15 returns leave 80/40 and capacity 20 |
| FC-014a | D, FR-19–21 | Dispute 20, reject refund 35, return 30, award 20. Repeat decision. One adjustment, 100/20, capacity zero. In a separate rejection branch capacity returns to 20 after refund 30 |
| FC-014b | FR-20 | Exercise responses before, exactly at and after virtual deadline. Under the proposed rule equality is late. Restart with an overdue timer and verify one decision |
| FC-021 | E, FR-16–18 | Compare independent statement rows for match, duplicate, ambiguous, conflict and missing on each side. Reimport creates no case or financial effect. Malformed statement rejects atomically |
| FC-022 | FR-04–09 | Lose the acceptance reply or engine ID. Retry same order with same and different keys. Recover original binding or block with diagnostics. No replacement while uncertain |
| FC-023 | FR-22–24 | Replay on three fresh platform, store and bank fixtures. Compare normalized effects, journals, cases and fulfilment. Inject divergence and report first mismatch. Quarantine stale events after reset |
| FC-024 | Scenario F, FR-06–09 | Restart during uncertain compensation. Execute the sequence below through both clients |
| FC-027 | [Scenario G](m3-test-strategy.md#g-partial-refund-recovery-after-lost-acknowledgement-and-merchant-restart), [FR-14–15](../requirements/m3-application-sandbox.md#3d--refunds-and-reconciliation) | Partial refund USD 40 against a confirmed USD 100 collection loses its reply and delays `refund.succeeded` before merchant restart. Reject competing USD 61 without reservation or funds movement; recover one refund ID across original and equivalent new keys and conflict on changed amount; converge across retry/delivery races, unavailable/conflicting evidence and a second restart to one USD 40 credit/debit, balanced linked postings, USD 60 capacity and matched reconciliation (**UNRUN**) |

### Scenario F — unsuccessful checkout with a lost reversal reply

1. Admit the original order, hold 50 and apply one buyer debit. Participant balances become 50/20. Record authorization, transfer and leg identities.
2. Reject the merchant credit definitively. Apply the source reversal and suppress its acknowledgement. Participant balances return to 100/20 while platform evidence remains inconclusive.
3. Keep reversal status unavailable. Restart the recovery worker. Retry confirmation with the original key and a new key for the same order. Expect UNKNOWN / REVERSE_DEBIT, no replacement collection, no fulfilment and no premature release of the unresolved hold.
4. Restore status lookup and resolve the original reversal twice. Verify one applied debit, zero merchant credits and one applied reversal. No successful capture journal. Verify zero net movement independently on both sides.
5. Inspect the authorization separately. Release any eligible remainder and confirm zero reserved before allowing a fresh attempt. Preserve links between the failed attempt, reversal and any subsequent attempt.

The transfer-level precedent is FC-005a. Merchant restart, order uniqueness and fulfilment are additional observations.

### Scenario G — partial refund recovery after lost acknowledgement and merchant restart

1. Start from the separately labelled USD 100 fixture (`m3d-usd100-partial-refund-restart`, buyer `200.00000000` / merchant `50.00000000`, zero fees). Confirm a `100.00000000` USD collection (`100.00000000` / `150.00000000`, capacity `100.00000000`). Persist the order, `collectionId`, refund `businessRef` and original command key in the Spring Boot store's PostgreSQL database before dispatching a `40.00000000` USD partial refund.
2. Apply (or reserve under uncertainty) the `40.00000000` USD refund in FinSim, drop the HTTP acknowledgement, delay the `refund.succeeded` notification and terminate the merchant process while keeping its PostgreSQL database intact. Keep the applied financial state (`140.00000000` / `110.00000000`, `60.00000000` capacity) separate from the store's unconfirmed knowledge.
3. While the store still lacks confirmation, submit a distinct `61.00000000` USD refund against the same collection. Require `409 RETURN_CAPACITY_EXCEEDED` with zero claim reservation, zero work items, zero participant legs and zero ledger postings.
4. Restart the store and exercise the original command key, an equivalent request under a new key with the same `businessRef` (recovering the single `refundId`), and a changed amount under that `businessRef` (`409` conflict without mutation). Run controlled schedules for retry before delivery (`G1`), delivery before retry (`G2`) and concurrent retry plus duplicate delivery (`G3`).
5. Exercise unavailable or conflicting evidence during recovery and a second merchant restart after durable `PENDING` receipt/checkpoint or uncertain binding commit. Preserve uncertainty and the `40.00000000` reservation without premature release, block unsafe claims on conflict, and complete local confirmation once after authoritative evidence is restored.
6. Repeat status reads and redeliver current and older refund events after recovery. Verify one `40.00000000` USD buyer credit, one `40.00000000` USD merchant debit (`140.00000000` / `110.00000000`, `D/C/R = 1/1/0`), one balanced return journal linked to the capture transfer, one completed refund on the `PAID` order, `60.00000000` USD remaining capacity (counting reservation-to-settled conversion once) and `MATCHED` statement reconciliation. See the full acceptance matrix, verdict gates and open ADR decisions in [m3-test-strategy.md](m3-test-strategy.md#g-partial-refund-recovery-after-lost-acknowledgement-and-merchant-restart) and [m3-traceability.md](../requirements/m3-traceability.md#4-functional-requirements). All branches remain **UNRUN** pending implementation.

## 5. Run and record evidence

From the repository root use JDK 21 and a working Docker environment for PostgreSQL Testcontainers. Run the selected suites with fresh task execution. This command targets the JVM baseline only.

```sh
./gradlew :finsim-api:test --rerun-tasks --tests '*.TransferWorkflowTests' \
  --tests '*.Adr0001StubBankRecoveryIntegrationTests' \
  --tests '*.AuthorizationLifecycleIntegrationTests' \
  --tests '*.HoldProtectionIntegrationTests' \
  --tests '*.StaleInProgressRecoveryIntegrationTests' \
  --tests '*.DoubleEntryLedgerIntegrationTests' \
  --tests '*.SimulationLifecyclePersistenceIntegrationTests' \
  --tests '*.SimulationMultiRunScenarioIntegrationTests' \
  --tests '*.AtmWithdrawalIntegrationTests'
```

Review the test XML under `finsim-api/build/test-results/test/` for skipped tests and failures. Attach a CI run or sanitized report and the exact scenario evidence to the tracking issue. A green build alone does not establish every matrix assertion. Use witnessed participant fixtures or isolated test probes where the public contract lacks observations. Never publish credentials or real financial records.

Use one [proposed v1 report](https://github.com/mhnuk2007/finsim/pull/465) per candidate, case branch, client, topology and attempt. For FC-025a–c and FC-026 use caseId FC-025 or FC-026 with branch a, b, c or shared-account respectively. Pin the definition and fixture before dispatch. Record both transfer identities, their signed account deltas and the barrier sequence from independent sources. Test for extra effects under other keys too. Keep the driver separate from read-only observers. An absent artifact cannot prove zero.

Use [strategy #457](https://github.com/mhnuk2007/finsim/pull/457) §§2, 5 and 9 and [traceability #458](https://github.com/mhnuk2007/finsim/pull/458) §8. The following is a review index into the evidence bundle. Only validated EXECUTION_EVIDENCE counts. Exclude illustrations and reject malformed submissions before verdict aggregation. Copy one evidence record per branch of a scenario. Use stable FC IDs in issues, tests and release notes. Preserve previous results by revision.

```text
FC ID / branch / matrix and report revisions / result / reviewer:
Trusted definition / client / topology / objective / interruption / recovery:
Execution ID / attempt number / prior ID / evaluator and ruleset / artifact manifest:
Commit / CI URL / suite and method / execution time:
Requirement or ADR / implementation issue / test revision:
Fixture version / run ID / seed / virtual time / fault stage:
Opening positions / operation, leg and business references:
Participant calls vs applied counts / before and after balances:
State / pending action / review flag / ordered trace:
Journal IDs and linked corrections / signed deltas / holds:
Recovery and replay attempts / event and fulfilment counts:
Expected vs observed / missing observations / evidence links:
Regression issue and retest, if applicable:
```

On a discrepancy, retain the original evidence and file a minimal reproduction. Re-run the affected row and its adjacent recovery paths after the fix. Record immutable links from collections to refunds, adjustments and reversals for later clearing analysis. M3 customer and merchant postings do not establish institutional finality.

## 6. Source index

These methods are entry points into the suites at the reviewed revision. Read the fixture and assertions before assigning coverage. The stub bank suite tracks its own balances. Mock-based tests alone cannot certify external bank behaviour.

| Code | API test suite | Representative methods |
|---|---|---|
| W | [TransferWorkflowTests](../../finsim-api/src/test/java/io/github/mhnuk2007/finsim/TransferWorkflowTests.java) | `happyPathTransferCompletes`, `concurrentResolveRequestsSerializeSafely`, `resolveWithPendingReverseDebitResolvesReversalAndNeverResendsCredit` |
| B | [Adr0001StubBankRecoveryIntegrationTests](../../finsim-api/src/test/java/io/github/mhnuk2007/finsim/Adr0001StubBankRecoveryIntegrationTests.java) | `executesSharedFourCaseFixtureAgainstRealStubBanks`, `inconclusiveQueriesNeverAuthorizeAnotherPayment`, `coversPendingUnavailableExplicitRefusalAndLostReversalReplyWithStubBanks` |
| H | [AuthorizationLifecycleIntegrationTests](../../finsim-api/src/test/java/io/github/mhnuk2007/finsim/AuthorizationLifecycleIntegrationTests.java) | `clockAdvanceDuringCaptureDefersExpiryUntilResolution`, `interruptionAfterRemoteCreditRecoversFromEvidenceWithoutRedispatch`, `staleOwnerCannotPublishAndNextBootCanFinishTheDurableTransfer` |
| P | [HoldProtectionIntegrationTests](../../finsim-api/src/test/java/io/github/mhnuk2007/finsim/HoldProtectionIntegrationTests.java) | `protectsHoldsFromOrdinaryDebits` |
| S | [StaleInProgressRecoveryIntegrationTests](../../finsim-api/src/test/java/io/github/mhnuk2007/finsim/StaleInProgressRecoveryIntegrationTests.java) | `concurrentClaimAllowsOnlyOneWinner`, `recoversStaleInProgressAfterSettleJournalWithoutDuplicatePostings` |
| L | [DoubleEntryLedgerIntegrationTests](../../finsim-api/src/test/java/io/github/mhnuk2007/finsim/DoubleEntryLedgerIntegrationTests.java) | `databaseConstraintTriggerRejectsRawSqlUnbalancedEntry`, `thousandRandomizedTransfersPassAuditEquivalence` |
| R | [SimulationLifecyclePersistenceIntegrationTests](../../finsim-api/src/test/java/io/github/mhnuk2007/finsim/SimulationLifecyclePersistenceIntegrationTests.java) | `captureAndRestoreReproducesDeterministicStateAndIsolatesIdempotencyKeys`, `preCommitAbortVsPostCommitFailedRestoreAndResetRecovery` |
| M | [SimulationMultiRunScenarioIntegrationTests](../../finsim-api/src/test/java/io/github/mhnuk2007/finsim/SimulationMultiRunScenarioIntegrationTests.java) | `fiftyConsecutiveRandomizedScenariosMaintainIsolationAndBalances`, `equivalentSeedsFromRestoredSnapshotProduceIdenticalOutcomes` |
| A | [AtmWithdrawalIntegrationTests](../../finsim-api/src/test/java/io/github/mhnuk2007/finsim/AtmWithdrawalIntegrationTests.java) | `partialDispenseIssuesExactCompensatingCreditAndEmitsAllTraceStages`, `handlesCompensationRecoveryManualReviewAndConflictingOutcomes` |
