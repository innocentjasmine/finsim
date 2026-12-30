# FinSim architecture transition plan

**Proposed · 28 December 2026 · Reviewed against [main at 7019a35](https://github.com/mhnuk2007/finsim/tree/7019a352901173aba62fccc0671511d2a7ea4099)**

Move from a financial network simulator to an application sandbox in independently testable steps. A developer should be able to interrupt a checkout, recover the original operation and explain every posting and fulfilment decision. Existing transfer, authorization and ATM clients must continue to work throughout the transition.

## 1. Authority and scope

The [current roadmap](../roadmap.md) commits M3 to disputes, reconciliation and recorded replay. [Consultation #450](https://github.com/mhnuk2007/finsim/issues/450) proposes expanding M3 with merchant checkout and moving institutional settlement to M6. This plan describes that option. It does not adopt the roadmap, assign issues, approve ADRs or expose endpoints.

If checkout is deferred, retain the M2 evidence and exercise the original M3 commitments against verified transfers and independent participant fixtures. Skip merchant migrations, shipping and inbox gates. Record revised acceptance criteria before starting that track. If only a phase is delayed, keep its writers disabled and ship earlier phases only within their proven scope.

| Input | Use |
|---|---|
| [Glossary #445](https://github.com/mhnuk2007/finsim/pull/445), [vision #446](https://github.com/mhnuk2007/finsim/pull/446), [domain model #447](https://github.com/mhnuk2007/finsim/pull/447) | Terminology, product boundaries and worked financial effects |
| [Sandbox architecture #448](https://github.com/mhnuk2007/finsim/pull/448) | Application and participant boundaries |
| [M3 SRS #451](https://github.com/mhnuk2007/finsim/pull/451), [M3 SDD #452](https://github.com/mhnuk2007/finsim/pull/452) | FR and NFR identifiers, design proposals and transaction boundaries |
| [Correctness matrix #455](https://github.com/mhnuk2007/finsim/pull/455) | FC identifiers, observation points, source tests and evidence template |

These PRs are review inputs. Pin their reviewed revisions in each delivery issue. Follow [governance](../../GOVERNANCE.md) and the [ADR rules](../../CONTRIBUTING.md#when-you-need-an-adr). Allow at least seven days of public comment before approving an ADR. Record changes to contracts, state machines, module boundaries and locked rules before implementing the affected behaviour.

## 2. Preserve the engine and add one application boundary

```mermaid
flowchart TD
    Legacy["Existing platform clients"] --> Platform["Existing platform API"]
    Store["Spring Boot store"] --> Merchant["Proposed merchant API"]
    Store --> StoreDB["Store database"]
    Python["Python client"] --> Merchant
    Merchant --> Commerce["Commerce module"]
    Commerce --> Records["Commands, claims and events"]
    Commerce --> Engine["Public authorization and transfer services"]
    Platform --> Engine
    Engine --> Ledger["Platform ledger"]
    Engine --> Banks["Independent synthetic participants"]
    Operator["Operator harness"] --> Lifecycle["Simulation controls"]
    Operator --> Evidence["Independent evidence and replay"]
```

The diagram shows runtime responsibilities. In 3A both reference clients use existing platform APIs. From 3B they adopt the merchant surface as each operation becomes available. Select one adapter per order and pin it through recovery. Never send the same financial command through both paths for comparison.

| Component | Keep | Introduce incrementally |
|---|---|---|
| `finsim-core` | Exact money and domain invariants | Add shared types only when multiple owners require identical semantics. Keep merchant HTTP types outside core |
| `finsim-registry` | Institution identity, network membership and routing | Validate fixture destinations against permitted membership. Keep merchant access policy separate |
| `finsim-sim` | Coordinator, virtual time and deterministic fault behaviour | Add lifecycle coordination only through reviewed interfaces. Keep external store orchestration in the harness |
| `finsim-api` | Existing transfer, authorization, ATM, ledger and simulation owners | Add a Spring Modulith commerce module, engine-owned lookup ports, repair, event polling and case handling |
| `finsim-cli`, Cockpit and site | Existing commands, output shapes, Demo and Live distinctions | Add supported workflows after contract tests. Mark harness-only behaviour explicitly |
| Sample banks and ATM | Existing participant contract and optional ATM support | Add independent observation fixtures without requiring new operations from every participant |
| Reference clients | Separate application ownership | Spring Boot store with its own database and a Python HTTP client. Share examples and expected results, never persistence |

The dependency rule is one way. Commerce consumes public application services. Engine modules must remain usable without commerce. Do not import another module's internal repositories. Keep active-run resolution at a permitted boundary and pass the pinned identity inward. In particular, simulation already depends on ledger. Avoid introducing a reverse dependency. Verify with `ModularityTests` and `ArchitectureRulesTests`.

Use the existing [Gradle project structure](../../settings.gradle.kts). One new application module inside the API does not require another deployable financial engine, broker or cloud service.

## 3. Sequence and decision gates

```mermaid
flowchart TD
    Base["M2 baseline and evidence"] --> Decision{"Expanded scope adopted?"}
    Decision -->|Deferred| Existing["Transfer-based M3 scenarios"]
    Decision -->|Yes| A["3A independent clients"]
    A --> Identity{"Is recovery safe under interruption?"}
    Identity -->|Unsafe redispatch| Block["Block dispatch and revise design"]
    Block --> A
    Identity -->|Proven or safely blocked| B["3B commands and recovery"]
    B --> C["3C checkout and delivery"]
    C --> D["3D returns and reconciliation"]
    D --> E["3E decisions and replay"]
    E --> Release["Release evidence review"]
    Existing --> Release
```

A safe block is acceptable only for an explicitly documented ambiguous case. It requires durable diagnostics, an operator procedure and proof that no replacement operation can escape. Successful reference flows must still complete.

### M2 — establish a reproducible baseline

1. **Financial correctness.** Run FC-001 through FC-010, FC-015 through FC-020 including lettered branches. Record independent balances, applied leg counts, transfer state, pending action, journals, reservations and trace. Preserve failed and incomplete rows.
2. **Contracts and reads.** Inventory the [OpenAPI contract](../../contract/finsim-v1.openapi.yaml), [API catalogue](../api-catalogue.md), sample clients and supported observations. Track [ledger reads #172](https://github.com/mhnuk2007/finsim/issues/172) and [participant inquiry #171](https://github.com/mhnuk2007/finsim/issues/171) separately. Label any isolated probe and its limitations.
3. **User experience.** Record existing CLI, Cockpit and sample-bank workflows. Exercise Demo and Live separately. Capture setup prerequisites and accessibility regressions.
4. **Release readiness.** Pin JDK, PostgreSQL, fixture, seed, migration history, application revision and environment. Record test duration, errors, throughput and recovery backlog. Rehearse an upgrade on a disposable copy.

The matrix includes explicit evidence gaps. A test name or green build cannot close them. Keep investigation and prototype work separate from claims of release readiness.

### M3 — expand one capability at a time

| Gate | Required before enabling the phase | Exit demonstration | If the gate fails |
|---|---|---|---|
| 3A · FR-01–03 | Approved experiment scope, versioned fixtures and baseline evidence | Spring Boot and Python reproduce the same lost reply through existing APIs. Exercise FC-011a/b and FC-024 with labelled harness steps. Replace the test adapter without changing order logic. Record duplicated client work | Keep the harness private. Do not freeze the merchant API |
| 3B · FR-04–08 | Review engine lookup, module boundaries, command identity, receipt semantics and repair | FC-022 and FC-024. Crash before receiving a transaction ID. Recover the original binding or block safely. Race equivalent and conflicting keys. Show one collection objective per scoped order | Stop admission. Retain original keys and inspect incomplete bindings |
| 3C · FR-09–13 | Review automatic capture, event order, cursor expiry, lifecycle exclusion and store decision policy | FC-011a–d and FC-024. Exercise cancellation races, unexpected partial capture, missing notifications and repair after engine commit. One confirmed collection and one eligible fulfilment decision | Stop confirmations and shipping dispatch. Preserve pending receipts and financial recovery |
| 3D · FR-14–19 | Review shared return capacity, refund identity, dispute opening and independent statement format | FC-012, FC-013, opening branch of FC-014a and FC-021. Race claims, import twice and reject malformed statements atomically | Freeze new claims and imports. Preserve existing reservations, deadlines and evidence |
| 3E · FR-20–24 | Review case transitions, adjustment identity, deadlines, replay compatibility and reset safety | Complete FC-014a/b and FC-023. Run representment and arbitration, repeat an award, inject replay divergence and reject stale deliveries | Stop new actions and replay execution. Retain due work for a compatible recovery worker |

Exercise lifecycle safety before the first durable command in 3B. Until cross-system coordination is demonstrated, prohibit reset and restore for active commerce fixtures. Use fresh disposable fixtures instead. FR-24 verifies the full integration in 3E.

## 4. Data migration and activation

The API uses [Flyway and Hibernate schema validation](../../finsim-api/src/main/resources/application.yml). Choose the next available migration number at implementation time. The names below describe responsibilities, not committed table names or configuration properties.

| Order | Additive change | Verification before enabling writes |
|---|---|---|
| 0 · Inventory | Record current migration checksums, run IDs, opening positions, unresolved work, snapshots and supported binaries. Take a coordinated, quiescent backup of the test installation | Restore into an isolated environment. Compare registry, history, postings, holds and participant balances |
| 1 · 3A | Provision a separate store schema, local credentials, independent banks and a fresh fixture per CI job | Start without commerce. Prove the store cannot query platform tables or use operator credentials |
| 2 · 3B | Add fixture profiles, intents, attempts, command receipts, engine bindings and the durable logical work record (ADR 0012 §10: step uniqueness, execution vs observation mode, ownership, generation and epoch). Enforce scoped order uniqueness, operation key uniqueness and one active or uncertain attempt | Validate clean install and upgrade, lookup by original identity, conflict handling, restart with wakeups disabled and blocked-work discovery |
| 3 · 3C | Add unique collection references and ordered event streams. Separately migrate store receipts, checkpoints, decisions and shipping jobs | Deploy readers and repair first. Test event commit order, receipt recovery and uniqueness before starting automatic collection |
| 4 · 3D | Add shared claims, refund business references, statement identities, source rows, comparison records and dispute reservations | Reconcile available capacity from original collections and claims. Reject duplicate logical returns and cross-scope references |
| 5 · 3E | Add case actions, decision-linked adjustments, versioned recordings and replay results | Verify deadline recovery, one adjustment per decision, compatible import and sanitized exports |

For every step:

1. **Expand.** Apply new migrations to empty and populated PostgreSQL databases. Never edit an applied migration. Test expected locks and constraint validation with representative data. Check older binaries against the expanded schema, including their Flyway startup behaviour.
2. **Prepare readers.** Deploy a compatible build with new admission and dispatch disabled. Validate startup, old routes and read-only diagnostics. Separate switches for admission, execution, repair and shipping are proposed controls. If unavailable, stop the affected processes explicitly.
3. **Populate only proven mappings.** Existing transfers remain platform history. Never infer a merchant order, refund identity or fulfilment from amount, timestamp or balance. Any necessary backfill must be restartable, scoped, counted and checked for duplicates. Quarantine ambiguous mappings.
4. **Activate.** Enable one isolated fixture. Confirm expected account deltas, journal counts and run ownership. Expand only after the phase gate passes. Never run incompatible workers against the same queue.
5. **Retain.** Keep old fields, readers, command identities and evidence for the recoverable lifetime of the run. Destructive cleanup requires its own compatibility decision, migration and recovery rehearsal.

### Transaction boundaries during cutover

```mermaid
sequenceDiagram
    participant S as Store
    participant C as Commerce
    participant E as Engine
    participant B as Participant
    S->>S: Save order and stable command key
    S->>C: Confirm order
    C->>C: Commit attempt and work identity
    C->>E: Execute using stable engine key
    E->>B: Apply original leg
    B-->>E: Applied
    E->>E: Finish confirmed operation
    E--xC: Response lost during deployment
    C->>E: Look up binding and current evidence
    E-->>C: Original confirmed collection
    C->>C: Commit collection and event once
    S->>C: Poll events
    S->>S: Commit receipt and checkpoint
    S->>S: Process pending receipt and shipping decision
```

This successful repair requires proof of the complete operation. A single confirmed leg is insufficient. Commit local work before external calls. Hold no database row lock across HTTP. Use version and owner checks before publishing a completion. A timeout or expired worker lease alone cannot justify redispatch.

## 5. Backward compatibility contract

| Surface | Invariant | Regression evidence |
|---|---|---|
| Platform HTTP | Preserve paths, validation, error semantics, idempotency and existing status meanings. Keep proposed merchant operations separate | Diff OpenAPI against the release baseline. Run old requests against the candidate, including invalid and duplicate requests |
| Participants | Preserve health, capabilities, payment and payment-status operations. ATM extensions remain optional. A merchant never calls the participant payment endpoint | Run existing sample-bank conformance and ATM scenarios. Test a participant without optional capabilities |
| Transfers and holds | Follow [ADR 0001](../adr/0001-resolving-unknown-transfers.md). Preserve UNKNOWN, original identities, pending actions and reservations. A replay response may precede the current state | Compare original command response with current transfer and authorization reads. Exercise FC-002–006 and FC-009–010 |
| Ledger | Preserve exact scale-eight accounting, per-currency balance and append-only history. Commerce must never post a second copy | Compare [ledger](ledger.md) projections, journal replay and participant observations separately |
| Simulation | Preserve pinned runs, exclusive lifecycle operations and boot-scoped snapshot limitations | Exercise FC-015a/b, old cursors, stale worker ownership and concurrent jobs |
| CLI, web and docs | Preserve existing commands, JSON output, Demo and Live labels and documented examples | Run applicable CLI, web, Playwright and documentation jobs. Keep future features out of current quickstarts |
| Store and operators | Derive merchant and destination from trusted fixture configuration. Separate merchant and operator access. Use synthetic data only | Deny cross-scope reads and commands, operator routes from the store, stale credentials and leaked secrets in exports |

For access expiry use wall time. For financial deadlines use the virtual clock. Treat existing admin and fault switches as operational controls only. Do not infer merchant isolation from them.

## 6. Rollback and interrupted work

Stop promotion on any duplicate financial effect, unexplained account delta, lost reservation, unsafe replay, missing recovery identity, cross-run leak, incompatible migration or duplicate fulfilment decision. Record the deployed revisions and isolate the affected fixture before changing data.

```mermaid
flowchart TD
    Stop["Stop admission and new dispatch"] --> Observe["Inventory in-flight work and evidence"]
    Observe --> Effects{"External effect possible?"}
    Effects -->|Yes or unknown| Repair["Keep compatible recovery code"]
    Repair --> Proof{"Original outcome proven?"}
    Proof -->|No| Hold["Quarantine and investigate"]
    Proof -->|Yes| Reconcile["Reconcile journals, holds and jobs"]
    Effects -->|No| Compatible{"Prior build safe on current schema?"}
    Compatible -->|Yes| Revert["Revert application only"]
    Compatible -->|No| Forward["Deploy forward repair"]
    Revert --> Verify["Repeat affected acceptance gates"]
    Forward --> Verify
    Reconcile --> Verify
```

### Operator checklist

1. Stop new admissions, dispatch and shipping for the affected scope. Drain work permits with a bounded wait. Fence stale workers. Record any operation that might still be in flight. Preserve logs, run and boot IDs, command bindings, claims, event positions and store checkpoints.
2. Inspect participant effects independently of platform state. Inventory pending authorizations, partial captures, outstanding reversals, unsettled return claims, dispute deadlines and uncertain shipments. Do not delete jobs or release holds to empty a backlog.
3. Select the recovery path below. Keep a compatible reader and recovery worker available. Start with inspection only. Permit financial recovery solely through the original engine identity and applicable state machine.
4. Reconcile exact account deltas, journal and participant counts, remaining reservations, case outcomes and store decisions. Keep unproven work blocked. Document outstanding exceptions and ownership.
5. Restore reads first, then controlled recovery, then one fresh test order. Resume normal admission only after the affected gate and inherited regression checks pass. Record who authorized reopening and link the evidence.

| Failure point | Safe action | Prohibited shortcut |
|---|---|---|
| Migration or startup fails before new writes | Stop rollout, inspect Flyway history and actual schema. Revert the binary only after proving compatibility or use a forward fix | Blind migration repair, dropping columns or assuming old startup succeeds |
| Command accepted, engine ID missing | Recover by original run, operation, key and equivalent payload. Fence any previous owner | New key, new provider or a guessed match |
| Engine completed, commerce missing | Rebuild the local transition and event from verified evidence once | A second capture or ledger posting |
| Receipt persisted, worker interrupted | Scan pending receipts without rewinding the cursor. Deduplicate redelivery | Waiting indefinitely for another event |
| Shipping or adjustment outcome unknown | Query the original reference. Preserve the claim or suspend shipping for review | Reissue solely because the reply was lost |
| Restore fails after platform commit | Respect FAILED_RESTORE, stop financial work and preserve affected evidence. Use the documented reset recovery only after external work is isolated | Treating reset as compensation or proof that banks rolled back |

A [simulation snapshot](simulation-lifecycle.md) cannot reverse a participant debit, rewind a store database or restore callbacks across JVM boots. A new active run cannot inherit pending commands silently. Quarantine prior-run work if compatible recovery cannot prove ownership. A coordinated backup restore is suitable only for an isolated rehearsal or a proven consistent recovery point with external effects accounted for. Never restore a single database to erase a financial operation.

## 7. Worked migration rehearsals

**Lost reversal reply (FC-024).** Start with buyer USD 100 and merchant USD 20. Attempt 50. The source applies the debit, the destination rejects credit and the source reverses the debit but loses the reply. Stop the worker during deployment. Even if participant balances are again 100/20, retain UNKNOWN with REVERSE_DEBIT until the original reversal is proven. Retry confirmation with the same and a different key. Neither may create replacement work. Verify one applied debit, one reversal, zero merchant credits, no successful capture journal and zero fulfilments. Confirm release of any residual hold before permitting a fresh attempt.

**Refund during upgrade (FC-013).** Collect 50 and return 15 under a stable business reference. Lose the response and switch to the compatible recovery build. A new request key with the same logical reference and equivalent payload must recover the original refund identity and outcome without another return (matching FR-15 in #451, #457 and ADR 0010 in #459). Capacity remains 35. A changed amount conflicts. A distinct legitimate return of 15 leaves 20. Check the original collection remains unchanged.

**Worker fencing during rollback.** Pause an older worker after it commits durable dispatch preparation, begin rollback with admission disabled, fence the old owner and transfer recovery ownership to the compatible build. Resume the original worker and verify it cannot commit a stale completion, initiate a replacement operation or bypass generation and ownership checks; verify the compatible recovery worker discovers the original binding and converges on one financial outcome.

**Store restart (FC-011c/d).** Commit receipt and cursor, then kill the worker before fulfilment. Restart with no further events. For an eligible order expect one receipt, decision and shipping job even after redelivery. In a separate race pause after reading PAID v4, commit refund v5 and delay its event. A local order lock cannot serialize a remote refund. Block if already known, cancel queued shipping where possible, investigate uncertain dispatch and escalate shipped orders under store policy.

## 8. Evidence and release decision

Run repository checks from the root with the supported toolchain and Docker available for integration tests.

```sh
./gradlew spotlessCheck
./gradlew build
npx --yes @stoplight/spectral-cli@6 lint --ruleset .spectral.yaml contract/finsim-v1.openapi.yaml
```

Use the [CI workflow](../../.github/workflows/ci.yml) for applicable browser, site, edge and contract jobs. Run the focused suites from #455 and inspect skipped tests. A green documentation PR does not prove runtime migration safety.

| Cross-phase gate | Required evidence |
|---|---|
| Financial correctness and restart | Zero duplicate effects or decisions, exact balances, interruption at each durable boundary and independent observations |
| Isolation and replay | Two parallel jobs can reuse order references and keys. Three fresh executions agree after identity normalization. Inject one deliberate divergence |
| Compatibility and access | Old-client regression report, Java and Python results, negative authorization tests and sanitized exports |
| Operability and performance | Trace from order to posting and shipment, oldest unresolved work, error counts, backlog, throughput and p50/p95/p99 on stated hardware. Agree budgets after 3A |
| Usability | Observe at least three first-time users. Target a median of 15 minutes from installed prerequisites to verified payment. Report downloads separately. Check keyboard use, focus and text status |
| Upgrade and rollback | Empty install, populated upgrade, disabled-feature startup, rollback rehearsal before writes and forward recovery after an ambiguous effect |

Apply gates when their capability first appears and repeat them for later phases. The delivery owner records the result and a maintainer reviews it. Record PASS, FAIL, INCOMPLETE or UNRUN per applicable row. Only PASS satisfies a mandatory gate. Distinguish measured targets from hard requirements. Explain any inapplicable gate and record scope changes through governance.

Copy this record into the phase tracker:

```text
Phase / owner / reviewer / date:
Source and target revisions / ADRs / SRS and FC IDs:
Implementation issue / migrations / feature and worker settings:
Fixture / seed / run and boot identities / participant versions:
Regression tests / CI and independent evidence links:
Upgrade and rollback results / unresolved cases:
Decision / limitations / next safe activation step:
```

After adoption synchronize the roadmap, README, API catalogue, examples, CLI, Cockpit, site and release notes with capabilities actually delivered. Preserve durable links between original postings, reversals, refunds, chargebacks and corrections. Later milestones can use those records for clearing eligibility. Customer and merchant postings alone do not establish institutional finality.
