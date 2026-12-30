# Financial evidence report v1

**Proposal for review · 28 December 2026 · Schema version 1.0**

This document proposes a portable report for a single required test branch on one candidate build. It defines how to represent and evaluate a run. It does not record a release decision. The accompanying examples use synthetic observations for a subset of Scenario F. They demonstrate the reporting rules only. No bank, merchant or worker was run to generate them.

**Decision requested.** Agree on the reporting vocabulary before defining lifecycle and replay interfaces. Keep the first change limited to this specification, the [JSON Schema](../../contract/testing/financial-evidence-report-v1.schema.json) and four [illustrative reports](../../contract/testing/examples/). Review shared M3 fixtures and the general evaluator separately.

## 1. What question does the report answer?

A payment can be rejected while the verification passes. In Scenario F, a buyer's debit is reversed. Both participant balances return to their starting values before the platform can confirm the reversal. A correct system keeps the hold during uncertainty, blocks a replacement and prevents shipment. A final balance alone cannot establish those properties.

The terms MUST, SHOULD and MAY express requirements of this proposed format. Examples and candidate case numbers are advisory. Use synthetic data only.

| Item | Authority | What it establishes |
|---|---|---|
| Approved experiment definition | Test owner, versioned before execution | Required branches, fixtures, expectations, sources, comparisons, topology and interruption barriers |
| Observation | Authorized inspection interface or labelled test probe | A particular value at a named checkpoint, or a reason the value could not be obtained |
| Financial outcome | Designated state observation | What happened to the operation at that checkpoint |
| Verification verdict | Independent evaluator | Whether the required claims follow from the available evidence |
| Promotion decision | Maintainer and applicable release gates | Whether all required branches, revisions and clients are covered |

## 2. Execution and authority

1. Freeze a versioned definition independently of the application being tested. Resolve the candidate revision, test revision, fixture, seed, topology and required assertions. Pin immutable artifact references or content digests. An opaque reference must be resolvable by an authorized reviewer.
2. The driver issues commands and controls faults. Only the financial engine and authorized recovery workers may change financial state during recovery. A collector MUST NOT resolve, retry, release a reservation, change a balance or repair a ledger.
3. Collect evidence at declared barriers, record each origin and preserve failed reads. A timeout is not a measured zero. Record calls separately from applied effects.
4. Validate structure, then evaluate against the frozen definition. The writer serializes the checks and verdict. A reviewer can recompute them without live network access using the supplied evidence bundle and trusted definition.
5. Publish sanitized evidence, diagnostics and reproduction inputs. A report is an index into supporting evidence. Its own assertions cannot authenticate an external fact.

A simulator may provide controllable responses and trustworthy internal state for a declared stub test. It cannot substitute for an independently observed bank when the profile requires a separate participant.

## 3. Report envelope

The schema uses JSON Schema Draft 2020-12. Parsers MUST reject duplicate object keys before schema validation. Reject unsupported versions and unexpected fields. Use UTF-8. Arrays of identifiers and all object references are case-sensitive. Use identifiers scoped to synthetic test data. Do not serialize framework objects or secrets.

| Field | Required meaning |
|---|---|
| `schemaVersion` | Literal string `1.0`. Pin the schema file by revision. Introduce incompatible changes through a new major contract. |
| `purpose` | `ILLUSTRATIVE` or `EXECUTION_EVIDENCE`. Illustrations MUST be excluded from every release calculation, including examples marked PASS. |
| `candidateRevision`, `testRevision` | Immutable revisions of the product and test suite. Use full Git SHAs or equally stable build identities for actual evidence. |
| `definition` | Case, branch, versioned profile, trusted definition reference, fixture, objectives, targets, interruption and recovery. The reference MUST resolve outside the supplied report. |
| `components` | Nonempty planned topology. Identify each role, implementation revision, behavior profile, process group, persistence, storage group, capabilities and reset policy. Effective deployment must agree with the approved plan. |
| `attempt` | Absent for UNRUN. Otherwise unique execution ID, positive attempt number, environment, original simulation run, generation and workflow or local run reference. FAIL requires diagnostics. |
| `checks` | For executed reports, one ordered entry for every required observation, including unavailable entries. No entries are permitted for UNRUN. |
| `restart` or `restartMissingReason` | Exactly one for executed process termination cases. Omit both in all other cases. |
| `verdict` | Derived case result. The reader MUST recompute it before accepting an execution claim. |

### Lossless input validation

Validate the original UTF-8 bytes before binding a report to Java objects or converting numbers to binary floating point. Reject duplicate keys at any depth, non-JSON constants and invalid UTF-8. Every JSON number in v1 MUST be an unsigned canonical integer token matching `0|[1-9][0-9]*` in full, at most 9007199254740991. This covers counts, generations and attempt numbers. Apply field-specific bounds afterward. Reject `-0`, `1.0`, `1e0`, `1e-400`, `1.0000000000000001` and `9007199254740991.1`. A decimal money string is a separate type.

JSON Schema evaluates parsed values. It cannot recover the spelling or precision of a token already rounded by a parser. In Java use strict duplicate detection, check the Jackson integer token and original text, then use exact integer conversion. In Python reject `parse_float` and `parse_constant` tokens and validate the original `parse_int` string before conversion. A consumer with only a lossy parsed object cannot attest to lexical compliance.

For execution evidence reserve `example:`, `example-`, the literal `example` and `ILLUSTRATIVE` (case insensitive) in revision, profile, environment, evaluator and artifact identities and references. The schema blocks relabelling the supplied examples, including UNRUN. The evaluator MUST independently bind actual evidence to approved non-example inputs and an authorized execution. Replacing marker text proves nothing.

### Independent dimensions

Objectives can include recovery and conformance together. Each target in `systemUnderTest` MUST name a unique declared component. A component may have several roles. Use the same process group for in-process components and a shared store identity wherever components use the same database. The value `none` means there is no persistent store for that component. It does not imply a shared in-memory store. A separate process does not prove independent storage or independent measurement.

The fixture reference MUST bind the initial state, account roles, currency, amount, virtual origin, seed, ordered inputs, applicable behavior profiles and expected barriers. Retain actual rule selections, fault decisions and time advances in the execution bundle. Expose which roles initiated requests and which supplied responses. A profile requiring an unsupported capability cannot pass by dropping the check.

`interruption` describes NONE, SIMULATED_FAILURE or PROCESS_TERMINATION. `recovery` describes NONE, ORIGINAL_OPERATION, ISOLATED_REPLAY or RECORDED_REPLAY. Use a distinct report per guarantee. A replay can start from reconstructed state. A restart must retain the original work. V1 excludes simultaneous replay and live termination claims. A replay of recorded termination evidence remains a replay. A replay must never dispatch into the originating environment.

### Artifact manifest and evaluator identity

For every execution, including an incomplete one, record `attempt.evaluator` with a stable implementation ID, immutable version and versioned ruleset reference. Pin these in review records. Preserve the original evaluation when recomputing with newer rules. No evaluator or artifacts are claimed for UNRUN.

`attempt.artifacts` is a manifest of expected bundle entries. Each entry has a unique ID and relative path, a media type, producer component and immutable revision (a pinned object revision or content digest). Resolve paths only within the authorized offline bundle. Reject aliases, traversal, conflicting identities and mismatched content. Never follow arbitrary remote references from a report. The trusted plan and fixture references resolve separately in the approved input registry.

- Resolve `workflowRef`, `diagnosticsRef`, `restart.proofRef` and each `evidenceRef` by exact manifest ID. Verify the producer against the declared topology. Each observation artifact MUST identify the execution, component and observations by check ID. Multiple checks may reference one artifact. Select workflow, diagnostics and restart proof records by their respective roles when sharing a supervisor artifact.
- The immutable revision binds the artifact contents. A nonexistent manifest ID or contradictory binding is invalid input. A declared but unavailable file leaves its claims unverified. Retain the submission, record the gap and independently evaluate other available facts. A missing required artifact yields INCOMPLETE unless another contradiction proves FAIL. Never promote an unsupported PASS. If reissuing a report with a missing reading, supply the required placeholder instead of a fabricated value.
- Illustrations use symbolic entries without shipping any fake evidence files. Only their internal consistency is testable. Execution evidence requires actual independently resolvable artifacts.

## 4. Checks and provenance

Each assertion has a stable ID and binds one checkpoint, metric, subject, value kind, expected value, observation and result. Explicitly identify the account, order, operation, journal or leg the metric concerns. For aggregate counts the profile defines the full set of included identities. An operation-level count alone cannot exclude an accidental replacement operation with a new key. Include an order-wide check where applicable.

- **Expected.** Copy values, currency, type, subject, checkpoint and admissible source from the frozen plan. Never use observed output as the expectation. V1 compares typed scalar values for equality. For alternative legal outcomes define a pre-approved predicate over the whole group. Do not select a favorable branch after observing the result.
- **Observed.** Require the component ID, method and observation boundary even when evidence is missing. On a failed read this denotes the intended source. `OBSERVED` requires a typed value and evidence reference. `UNAVAILABLE` indicates an attempted read that could not produce a trustworthy value. `NOT_COLLECTED` indicates no reading was taken. Both missing states require a reason and forbid a value. Never use null, zero or an empty string as a substitute.
- **Provenance.** Resolve every source against the topology. An authoritative probe of a participant's own applied effects is different from a platform trace of outbound calls. Label recorded artifacts and controlled doubles. For an unavailable artifact, retain the submitted report but withhold the unsupported claim until the evidence can be evaluated.
- **Financial outcome.** When applicable, `definition.outcomeCheck` identifies the required STATE check for the original operation. Read the observation there. An unavailable outcome is unknown to the evaluator. An observed business state of `UNKNOWN` is a known observation. A required interim UNKNOWN can pass. A missing final lookup is incomplete. An authoritative UNKNOWN at a checkpoint that requires a definitive outcome contradicts that expectation.
- **Order.** The approved plan defines the barrier sequence. Use causal markers and committed evidence for concurrent cases. Array order by itself cannot prove that one transaction committed before another barrier opened.

### Authorized sources

The following mappings illustrate a frozen source policy. For every check match the declared component, observation method and boundary against the independently approved source, including when a reading fails. Match actual artifact origin against that same policy. A collector that packages a read must preserve the originating component. Substituting a stub for an independently required participant invalidates that profile.

| Assertion | Required origin |
| --- | --- |
| Applied debit or reversal | Original buyer participant |
| Applied credit | Receiving participant |
| Hold or release | Authorization owner |
| Transfer outcome and pending action | Transfer owner |
| Journal identities and counts | Ledger owner |
| Collection or PAID event | Commerce owner |
| Fulfilment decision and queued shipping job | Merchant store |
| Actual shipment | Receiver |
| Process exit and startup | Independent supervisor |

A store job cannot establish receiver delivery. A trace of requests cannot establish applied leg counts. Resolve unique component and check IDs and the optional outcome pointer before evaluation. For an executed case the pointer MUST select exactly one STATE check for the intended operation. For UNRUN validate against the trusted plan.

### Exact values

| Kind | V1 representation |
|---|---|
| MONEY | String with exactly eight fractional digits, up to 14 integer digits and a separate three-letter uppercase currency. Permit signed fractions including `-0.00000001`. Normalize zero to `0.00000000`. Reject negative zero, leading zeros, numeric JSON values, exponent notation and rounding. |
| COUNT | Integer between 0 and 9,007,199,254,740,991 inclusive, safe across JavaScript and other consumers. Counts must name the financial scope and exclude unrelated setup entries. |
| STATE | Nonempty identifier from the controlled vocabulary of the selected profile. For example `REJECTED` or `REVERSE_DEBIT`. |
| FLAG | JSON boolean only. |

For Java, parse decimal strings directly into BigDecimal after lexical validation. Require exact scale and range, with no rounding. Other implementations may use decimal arithmetic or scaled arbitrary-precision integers. Separate currencies, account scopes and observation times. A balanced journal can be duplicated. Verify the posting identities, expected account deltas, number of settlement effects and remaining holds separately. The report uses the signed amount convention in [ADR 0006](https://github.com/mhnuk2007/finsim/blob/c19989e0f80db37c06e98d7987d7b00486335713/docs/adr/0006-ledger-read-api.md#L58-L59). The schema avoids a negative lookahead by explicitly excluding negative zero.

## 5. Proving a restart

For a termination test, the plan must select the interrupted component, durable boundary, affected process group, retained stores, required records and protected operation. The supervisor must establish that the old process exited and a new incarnation started. Record the old and new run, generation, store and operation IDs, retained record references and whether a reset occurred. The proof reference must resolve to the interruption markers and independent continuity evidence for every required store and participant.

Keep partial proof even when a store cannot be inspected. For each protected record, freeze one `recordPresent` FLAG check at the continuity barrier with the record identity as subject, the owning component as source and `true` as expectation.

| Read at the required barrier | Observation | Result |
| --- | --- | --- |
| Record present under original identity | OBSERVED true | PASS for that check |
| Authoritative proof of loss | OBSERVED false | FAIL |
| Store could not answer | UNAVAILABLE with reason | INCOMPLETE |
| Probe did not run | NOT_COLLECTED with reason | INCOMPLETE |

Absence from a partial list cannot establish loss. When a restart summary exists, `retainedRecords` MUST equal the set of protected subjects confirmed present, possibly empty. Reject summary/check inconsistencies. If the summary itself cannot be established, supply `restartMissingReason` and keep every obtainable fact as a planned check or linked artifact. Include explicit continuity checks for any independently observable reset, changed binding or store loss. A proven contradiction still wins over missing proof. A timeout or eventually consistent lookup alone cannot prove destruction.

A changed process ID alone is insufficient. A new run, changed binding or destructive reset contradicts a same-operation recovery requirement. Inability to verify the process change, unavailable store evidence or a missing barrier leaves the claim incomplete unless another contradiction is proved. Deliberately resuming an old worker after lease expiry tests fencing. It cannot replace a process-termination test.

A lost acknowledgement is a separate injected fault. Keep its definition in the fixture even when the recovery worker is also terminated. Use operational time for restart and lease measurements. A virtual clock jump cannot prove a real process stopped.

## 6. Deterministic evaluation

The schema enforces shape and local relationships. The evaluator is responsible for reference resolution, coverage, independence, causal order, financial calculations, continuity and verdicts. It should be a pure function of the trusted definition and collected facts, independent of Spring, HTTP and database connections.

1. Reject an invalid document, unsupported schema, substituted expectation, missing or duplicate check ID, unknown component, conflicting identity or history cycle as invalid input. This is a validation error outside the four verdicts. A rejected input cannot supply a passing result. Retain raw evidence for investigation.
2. For a valid plan with no execution, emit UNRUN without an attempt or observations. For an executed case, include every required check. A missing reading must have a placeholder with a reason.
3. For a trustworthy observation, compare values using the plan's units and scope. A contradiction yields FAIL. A missing reading yields INCOMPLETE. Exact agreement yields PASS for that check. Independently verify underlying artifacts and any cross-check invariants. Never trust a reported result without recomputing it.
4. For executed cases, any proven contradiction takes priority over missing evidence. Otherwise an incomplete requirement blocks PASS. Require every applicable check and continuity condition to be satisfied for PASS. Reject mismatched submitted and recomputed verdicts.
5. To aggregate a nonempty suite, enumerate the required branches and topology combinations from the plan first. Missing executions count as UNRUN. Any FAIL yields FAIL. All UNRUN yields UNRUN. All PASS yields PASS. Every other mixture yields INCOMPLETE. An empty or invalid selection cannot pass.

A technical collection failure after dispatch is an executed case with unavailable evidence. An application rejection is a financial state. Neither should be classified by the shell exit code alone.

### Group predicates and alternative outcomes

A scalar equality cannot correlate the winner of a race with its closing balance. Where several complete outcomes are legal, the trusted plan MUST freeze a versioned group rule and its ordered input check IDs before execution. Copy the descriptors into `definition.predicates`. Each input MUST resolve once in the plan and, for executed reports, once in the checks. Require a reviewed evaluator implementation for each ID and revision. Reject unknown rules, duplicate bindings and unapproved inputs. Never execute report-supplied code.

For example, a proposed FC-026 may declare this descriptor.

```json
{
  "id": "SHARED_ACCOUNT_SINGLE_WINNER",
  "revision": "1",
  "inputs": ["a-terminal", "b-terminal", "closing-nonnegative", "debits"]
}
```

Keep the scalar expectations invariant across legal branches. Here, both terminal flags and the nonnegative flag must be true and the applied debit count must be one. The referenced input artifacts must also retain the **raw** per-operation outcomes, debit identities, currency and exact closing balance. Recompute each flag and the joint rule from those facts. With USD 70, two healthy definitive requests of 50 and 30, no fees or overdraft, accept only (A succeeds, B rejected, balance 20, debit A once) or (A rejected, B succeeds, balance 40, debit B once). A wins with 40 remaining is FAIL even when every scalar passes. Both failures, both successes and an overdraft also fail. Never copy a winning amount into the plan after execution.

Evaluate predicates alongside scalar results and continuity. A proven violation is FAIL, missing required raw facts are INCOMPLETE absent contradiction, and every predicate must pass for PASS. Retain the evaluated tuples and reasons in the workflow artifact, keyed by execution and predicate ID. An overall FAIL or INCOMPLETE can therefore coexist with passing scalar comparisons.

### Retrying and retaining evidence

Use a fresh execution ID on every attempt. Number attempts from one and require the previous execution ID on each subsequent attempt. Resolve links, require the same planned scope, reject cycles and preserve all prior revisions. A changed fixture or case definition starts a new series with an explicit link in the evidence register. Keep failed diagnostics and the successful rerun separately. Cite the reviewed attempt and disposition of earlier failures during promotion. Never overwrite a failure or merge the strongest observations from different runs.

Maintain three distinct decisions.

1. **Attempt verdict** is immutable for that execution. A retry does not overwrite it.
2. **Selected case verdict** comes from the explicitly designated eligible attempt for a required case, branch, client, topology and candidate. Record the execution ID, policy and selection rationale in the evidence register before aggregation. Never select by best result. Missing execution means UNRUN. Conflicting or unresolved selection blocks aggregation.
3. **Release disposition** records maintainer review of earlier failures and incomplete attempts. A later PASS cannot waive an unexplained earlier failure. Keep promotion blocked until the responsible reviewer records the investigation, disposition and supporting evidence.

Apply the suite rule above to selected cases only. Validate complete retry chains with consecutive numbers, one identity per execution and consistent candidate, test and profile revisions. A new process incarnation is distinct from a new test attempt.

## 7. Illustrative reports

The four files model the same narrow checkpoint profile of proposed [FC-024](https://github.com/mhnuk2007/finsim/blob/cf2ef5f7f2857d772ba36bf6fd9f669a85c7de4f/docs/testing/financial-correctness-matrix.md#L81-L89). References under `example:` are synthetic labels. The examples are independent illustrations, not successive retries. Their applicability is limited to the named subset. Even the PASS example cannot be used to close FC-024.

| Example | Financial outcome | Why the verdict follows |
|---|---|---|
| [PASS](../../contract/testing/examples/financial-evidence-pass.json) | REJECTED | The source reversal applied, uncertainty retained the hold, resolution rejected the transfer, release cleared the hold and the store recorded zero fulfilment decisions and zero shipping jobs. |
| [FAIL](../../contract/testing/examples/financial-evidence-fail.json) | REJECTED | Two debits are reported after replay. The missing shipping probe cannot mask that contradiction. |
| [INCOMPLETE](../../contract/testing/examples/financial-evidence-incomplete.json) | REJECTED | The store continuity probe and shipping-job count were unavailable. Four records are confirmed present. The fifth remains unverified. |
| [UNRUN](../../contract/testing/examples/financial-evidence-unrun.json) | No observation | A test definition exists without an execution. |

Each executed illustration contains 38 financial and business checks plus five protected-record checks. The fictional independent worker process is a test topology, not a deployment requirement. The UNRUN illustration declares the same plan without a fabricated execution.

The planned checkout starts with USD 100 and 20. The buyer authorizes 50 and the buyer bank applies the debit. The merchant bank refuses the credit. A reversal restores the balances to 100 and 20 while the platform retains an unresolved 50 hold. Compare participant balances and platform reservations separately. Require the hold after restart, then verify safe release and the absence of successful collection, paid event, fulfilment and shipping work.

A full execution must also prove both confirmation-key attempts, original leg and event identities, the two resolution responses, receiver-side observations where applicable and the independent client runs. Use [ADR 0013's worked cases](https://github.com/mhnuk2007/finsim/blob/40a06de9bd5f108dc97e35538e7f25f1eee3cfb2/docs/adr/0013-transactional-outbox-event-delivery-and-merchant-inbox.md#L449-L456) to separate a delivery attempt from a merchant decision.

## 8. Adoption plan

Start with [the existing four-case fixture](https://github.com/mhnuk2007/finsim/blob/c19989e0f80db37c06e98d7987d7b00486335713/contract/fixtures/adr0001-unknown-recovery-cases.json). Record post-resolution and post-replay applied counts separately. Treat the stub test as a separate profile from real participant processes. Four cases across four different sender implementations and three other receivers produce 48 directed experiments. Including four same-language pairs adds 16 cases with distinct processes for a total of 64. No restart or merchant cases are included in that total.

For [#455](https://github.com/mhnuk2007/finsim/pull/455), consider FC-025a for independent progress, FC-025b for disjoint accounts at one institution, FC-025c for an unavailable route and FC-026 for a shared account. IDs are provisional. For the shared-account test freeze both legal outcomes in one predicate. With 70 available, requests of 50 and 30, no fees and no overdraft, exactly one succeeds under healthy definitive processing. The remainder is 20 or 40 according to the winner. A pair of failures or a negative balance fails the test. Use the group rule in section 6.

For [#457](https://github.com/mhnuk2007/finsim/pull/457), specify the topology, permitted observations and interruption evidence per case. For [#458](https://github.com/mhnuk2007/finsim/pull/458), store the report reference and revision alongside each required branch. Do not introduce a mandatory full-matrix CI gate until runtime and resource costs are measured. This contract does not change CLI exit codes or establish a new deployment module.
