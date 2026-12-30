# FinSim M3 software requirements specification

**Application checkout, disputes, reconciliation and replay**

Version 1.0 · Final specification for review · 28 December 2026

Reviewers — lead maintainer and M3 contributors

[Baseline 3204253](https://github.com/mhnuk2007/finsim/tree/32042535619e65a19d8ebbabe943c96d543481c8) · [Roadmap consultation #450](https://github.com/mhnuk2007/finsim/issues/450)

## 1. Purpose and approval boundary

A store receives no reply after asking for USD 50. Can it find the original payment, determine whether money moved and ship exactly once? Can a tester later explain a refund or chargeback and reproduce the financial result?

M3 already includes disputes, reconciliation and recorded replay. The expanded scope under consultation in #450 uses a merchant checkout as the shared example and adds the requirements needed to run it safely. If checkout is deferred, keep the original three commitments and test them against existing transfers.

“Must” describes an acceptance condition for the proposed scope. “Should” describes a target. This specification creates no public API, migration or new engine state. Roadmap adoption, requirements approval and architectural decisions are separate steps.

## 2. Scope and users

| Actor | Responsibility |
| --- | --- |
| Application developer | Integrate a store through HTTP, recover interrupted commands and inspect evidence. |
| Synthetic buyer | Choose a test funding alias and exercise approval, rejection or uncertainty. |
| Merchant application | Own prices, orders, inventory, fulfilment, shipping and its processing records. |
| FinSim | Simulate financial operations, expose outcomes and link financial evidence. |
| Participant | Maintain independent synthetic accounts and report original leg outcomes. |
| Operator or tester | Provision fixtures, inject faults, advance time, import statements and replay cases. |
| Dispute reviewer | Examine synthetic evidence and record a reasoned decision under scenario rules. |

These roles describe responsibilities. The first release targets a private local installation with one merchant and one currency per scenario. It assumes no public user-management system.

**Required for the expanded M3.** A Spring Boot reference store, a Python HTTP client, automatic full collection, a pull-based event inbox, linked refunds, statement matching, disputes, chargebacks and recorded replay.

**Follow-on work.** Manual merchant capture, a hosted synthetic checkout page and outbound webhooks follow successful API and inbox recovery tests. They require separate acceptance criteria.

**Outside M3.** Split tender, merchant multi-capture, wallets, subscriptions, marketplace payouts, FX, institutional clearing and settlement, public multi-tenancy, live banking credentials and real payment processing. Existing engine capabilities remain available independently.

### Application integration

The store owns business decisions. FinSim supplies a provider-neutral merchant API over the same simulation engine used by network clients. The Python client exercises the same merchant contract independently. Only operators configure faults, fixtures and time.

```mermaid
flowchart TD
    Buyer["Synthetic buyer"] --> Store["Spring Boot store"]
    subgraph App["Merchant application"]
        Store --> Orders["Order management"]
        Orders --> Adapter["Payment adapter"]
        Orders --> Fulfilment["Fulfilment"]
        Adapter -->|Verified outcome| Orders
    end
    Python["Python client"] --> API
    Adapter --> API
    subgraph Platform["FinSim"]
        API["Merchant API"] --> Intent["Payment intent and attempts"]
        Intent --> Engine["Financial simulation engine"]
        Engine --> Ledger["Double-entry ledger"]
        Engine --> Inbox["Event inbox"]
        Engine --> Evidence["Trace and reconciliation"]
        Ledger --> Evidence
        API -->|Read events| Inbox
    end
    subgraph Participants["Synthetic participants"]
        A["Buyer bank"]
        B["Merchant bank"]
    end
    Engine --> A
    Engine --> B
```

Both clients pull events through the API. A notification prompts a current-state check before fulfilment.

## 3. Baseline and prerequisites

The current [OpenAPI contract](../../contract/finsim-v1.openapi.yaml) exposes transfers, resolution, trace, platform authorizations, faults, clock and lifecycle controls. A refund today is a separate transfer referencing the capture. The merchant operations below are proposed.

Begin with existing APIs. Document any test harness used for missing notifications or observations. Track ledger reads under [#172](https://github.com/mhnuk2007/finsim/issues/172) and participant inquiry under [#171](https://github.com/mhnuk2007/finsim/issues/171) separately. An independent test probe may supply evidence if its source and limitations are recorded. A missing required observation makes verification incomplete.

Use the [glossary](https://github.com/mhnuk2007/finsim/pull/445), [domain model](https://github.com/mhnuk2007/finsim/pull/447), [sandbox architecture](https://github.com/mhnuk2007/finsim/pull/448) and [ADR register](../adr/) as design inputs. Preserve the existing network and participant APIs, including all four mandatory participant operations and optional ATM support.

## 4. Financial rules

1. One merchant order in one run has one collection objective, at most one active or uncertain attempt and at most one successful collection. Different request keys cannot bypass this rule.
2. A hold reserves funds. A confirmed full collection requires matching order, merchant, amount and currency plus consistent engine evidence. An HTTP success, redirect, balance change or notification alone cannot authorize fulfilment.
3. Preserve uncertainty until the original operation is resolved. Keep an uncertain capture’s reservation. A transport timeout never proves rejection.
4. Use exact arithmetic. Reject invalid precision before creating financial effects. Every posted journal balances per currency. Verify the affected accounts separately.
5. Preserve original financial history. Link reversals, refunds, chargebacks and subsequent corrections to their source.
6. M3 proves customer and merchant postings. Institutional finality requires separate M6 evidence.

## 5. Functional requirements

### 3A — Reference integrations

| ID | Required behaviour |
| --- | --- |
| FR-01 | Provide a versioned local fixture with a permitted network, two synthetic participants, a funded buyer, merchant destination and known opening positions. Report missing capabilities before dispatch. |
| FR-02 | Run equivalent lost-reply exercises through a working Spring Boot reference store and a Python HTTP client. Identify which responsibilities each client had to implement. Repeat against the merchant contract once available. |
| FR-03 | Keep provider integration behind a store-owned interface. Changing to an independent test adapter must preserve order and fulfilment logic. Never switch providers to retry an uncertain operation. |

### 3B — Identity and recovery

| ID | Required behaviour |
| --- | --- |
| FR-04 | Create an intent from the order reference, amount and currency. Return a stable identity. Derive the destination from the permitted merchant profile. Reject unauthorized destination changes, unknown aliases, unsupported currency and non-positive amounts. |
| FR-05 | Bind each mutation to its command type, original scope, key and equivalent payload. Replay returns the original command result. Conflicting reuse must fail without a second effect. Current-state reads remain independent of replay. |
| FR-06 | Before dispatch, preserve enough information to recover the original attempt after interruption. Concurrent confirmations must return the same active operation or a conflict. |
| FR-07 | If the transaction ID never reaches the caller, recover the original reference from durable evidence or remain blocked. Report the run, order, attempt, last confirmed step, missing evidence and operator lookup procedure. Keep fulfilment and replacement blocked until evidence proves the outcome. Never select a payment by amount, timestamp or balance alone. Automatic redispatch requires proof of safe identity recovery. |
| FR-08 | Resolve an uncertain leg using the original transfer. Read current transfer and authorization evidence after recovery. A stale replay response cannot overwrite a newer outcome. When the destination rejects credit after debit, preserve `UNKNOWN` / `REVERSE_DEBIT` while reversal evidence is inconclusive. Block replacement and fulfilment across restarts and confirmation key changes. A new attempt requires proof of any required reversal and release of all remaining holds. |

### 3C — Collection and fulfilment

| ID | Required behaviour |
| --- | --- |
| FR-09 | Support automatic full collection. Allow safe cancellation before collection or release of an eligible unused hold. A cancellation racing with confirmation must produce one consistent outcome. An unexpected partial capture requires review and blocks another full charge. |
| FR-10 | Return the order reference, scope, exact amounts, attempt and transaction references, current outcome, outstanding recovery and evidence links. Distinguish pending work, uncertainty, rejection and confirmed payment. |
| FR-11 | Make each confirmed transition discoverable as one logical event. If the engine commits before the merchant view updates, recover the missing transition and event without repeating payment. |
| FR-12 | Provide a scoped pull inbox with stable event IDs, resource versions and resumable cursors. Support repeated delivery. Detect invalid or expired cursors and provide a documented resynchronization path. |
| FR-13 | The store must recover a missed notification through a current-state read. Duplicate, delayed or reordered events cannot cause a second fulfilment or regress the order. Preserve a durable fulfilment decision per order. Reconcile uncertain external shipping before resubmission. |

### 3D — Refunds and reconciliation

| ID | Required behaviour |
| --- | --- |
| FR-14 | Accept full or partial refunds against a confirmed collection, carrying a scoped `businessRef` that identifies the logical return independently of `Idempotency-Key`. Enforce uniqueness on source collection and `businessRef`. Preserve the original amount. Expose each return’s identity, `businessRef`, amount, currency, outcome and linked financial operation. |
| FR-15 | Reserve refundable value before dispatch. Concurrent claims cannot exceed capacity, and a repeated `businessRef` under a new `Idempotency-Key` must recover the original refund (when equivalent) or conflict (when changed) rather than create a second refund within remaining capacity. Retain uncertain reservations and release only after definitive failure or safe cancellation. Prevent overlap with dispute claims. |
| FR-16 | Accept a versioned synthetic JSON statement with source, statement identity, row identity, account, reference, direction, currency, amount and booking time. Reject a malformed statement atomically with row-level diagnostics. Add CSV later using the same validation and matching rules. |
| FR-17 | Match independently sourced rows to FinSim evidence. Identify matched, missing on either side, duplicate, conflicting and ambiguous records. Preserve source rows and matching rationale. Identical reimport creates no duplicate result or financial effect. |
| FR-18 | Keep unresolved discrepancies available for investigation. Record reviewer, evidence, reason and outcome. A match or manual review cannot silently change a posting. |

| FR-19 | Open a dispute against a confirmed collection with a synthetic reason, contested amount, evidence and deadline. Reject unsupported amounts and duplicate claims. Reserve contested value on opening without moving funds. Preserve earlier refund reservations and reject claims exceeding remaining capacity. |

### 3E — Chargebacks, dispute decisions and replay

| ID | Required behaviour |
| --- | --- |
| FR-20 | Support a merchant response, representment, escalation, arbitration and a recorded decision. Use virtual time for deadlines. Test responses before, at and after the deadline under a versioned rule. |
| FR-21 | A successful claim produces one linked chargeback adjustment per authorized financial effect. A rejected claim releases eligible capacity. Correct a posted adjustment through a new linked entry. Replaying a decision cannot duplicate an adjustment. |
| FR-22 | Record fixture and rule versions, seed, clock changes, commands, faults, participant outcomes and causal ordering. Export a sanitized scenario with expected evidence and a reproducible execution procedure. |
| FR-23 | Replay against fresh platform, participant and store fixtures. Compare normalized outcomes, signed balance changes, journal effects, event relationships, disputes and fulfilment counts. Report the first divergence and preserve diagnostic evidence. |
| FR-24 | Pin recovery to the original run. Prevent unsafe reset or restore during unresolved work. Reject stale cursors and quarantine earlier deliveries. Suspend financial dispatch during `FAILED_RESTORE`. |

### Return capacity

For each collection in its original currency, subtract posted refunds, outstanding refund reservations, posted chargebacks and outstanding dispute reservations from the collected amount. Capacity must never fall below zero. Count each amount once. Convert a reservation into a posting atomically and retain it during uncertainty. Release a rejected claim only after a definitive decision.

For a collection of 100, a posted refund of 20 and a dispute of 30 leave 50 available. Reserving another 15 leaves 35. Posting that refund leaves 35 unchanged. Rejecting the dispute restores capacity to 65.

## 6. Application contract and recovery decisions

The provider-neutral merchant HTTP interface must cover create, confirm, inspect, cancel, refund, inspect refund and read events. Specify statement, dispute and replay interfaces before their implementation. Publish examples for success, conflict, invalid input, recovery and missing evidence. Keep the participant payment endpoint internal to participant interactions.

| Observed evidence | Store decision |
| --- | --- |
| Intent created or funding method missing | Await confirmation. |
| Hold approved | Wait for collection. |
| Dispatch interrupted, outcome uncertain or records disagree | Block replacement and fulfilment. Recover the original operation. |
| Definitive rejection with no outstanding effect | Permit a new eligible attempt. |
| Exact full collection confirmed | Record payment and fulfil once. |
| Notification absent after collection | Read current evidence. Resume processing without recollecting. |
| Refund or dispute follows fulfilment | Record a separate financial outcome. Apply the store’s return policy independently. |

These are application decisions. Keep the existing transfer states unchanged. The SDD and ADRs will define wire names, error codes, storage, transaction boundaries and event publication.

### Payment lifecycle

The diagram describes merchant decisions. Each eligible retry keeps the same collection objective and receives a new attempt identity. Refunds and disputes have separate linked lifecycles. A confirmed collection remains part of the financial history.

```mermaid
stateDiagram-v2
    [*] --> Created
    Created --> Processing: Confirm
    Created --> Cancelled: Cancel
    Processing --> Authorized: Hold approved
    Processing --> Rejected: Rejected without outstanding effects
    Processing --> Uncertain: Outcome unknown
    Authorized --> Collecting: Automatic collection
    Authorized --> Cancelled: Safe release confirmed
    Collecting --> Paid: Full collection confirmed
    Collecting --> Uncertain: Reply lost
    Collecting --> Review: Partial or inconsistent evidence
    Uncertain --> Authorized: Unused hold proven
    Uncertain --> Paid: Full collection proven
    Uncertain --> Rejected: Failure proven and effects cleared
    Uncertain --> Review: Evidence insufficient
    Review --> Paid: Full collection proven
    Review --> Rejected: Failure proven and effects cleared
    Rejected --> Processing: Eligible new attempt
    Paid --> [*]
    Cancelled --> [*]
```

## 7. Worked acceptance scenarios

Use a fresh USD fixture for each scenario, with no fees or unrelated activity. The table below illustrates the successful collection path for A and B.

| Step | Buyer settled | Reserved | Available | Merchant settled |
| --- | ---: | ---: | ---: | ---: |
| Opening | 100 | 0 | 100 | 20 |
| Authorize 50 | 100 | 50 | 50 | 20 |
| A only, unresolved before platform posting | 100 | 50 | 50 | 20 |
| Full capture posted | 50 | 0 | 50 | 70 |
| Duplicate notification | 50 | 0 | 50 | 70 |
| Refund 15 posted | 65 | 0 | 65 | 55 |

**A — Lost bank reply.** The participant applies the credit and loses its reply. Its position may already differ from the platform. Resolve the original operation. Verify one successful debit, one credit, one capture journal and one fulfilment.

**B — Lost store notification.** Commit the collection, suppress delivery, let the store inspect the result and deliver the event twice. Verify one fulfilment using the store’s own records.

**C — Concurrent refunds and business identity.** After returning 15, capacity is 35. Submit claims of 25 and 20 concurrently. At most one can reserve capacity. If 25 wins and its reply is lost, only 10 remains available until resolution. A confirmed failure restores 35.

Also cover refund `businessRef` uniqueness against a fresh USD 50 collection:
- Same collection, same `businessRef`, and equivalent USD 15 payload under a new `Idempotency-Key` → recover the original refund identity and outcome without another reservation or movement, leaving USD 35 remaining.
- Same `businessRef` with a changed amount → conflict without changing the reservation or posting.
- Two independent USD 15 refunds with distinct `businessRef`s → both succeed, leaving USD 20.

**D — Dispute overlap.** In a fresh case collect 50 and contest 20. After reservation, 30 remains eligible. Reject a refund of 35. Return 30, then award the 20 claim. Total returned equals 50. Repeat the decision and verify no further movement. In a separate run reject the claim and verify capacity release.

**E — Statement import.** Supply a matching row, a duplicate, an incorrect amount and an ambiguous reference. Omit a known posting and include an unmatched external row. Verify each classification and repeat the import without changing balances or duplicating cases.

Also submit a malformed JSON statement containing one valid and one invalid row. Verify the error identifies the invalid row and neither row enters matching.

### F — Unsuccessful checkout with a lost reversal reply

[Financial correctness matrix #455](https://github.com/mhnuk2007/finsim/pull/455) · FC-024 · FR-06–09 · [Transition plan #456](https://github.com/mhnuk2007/finsim/pull/456) · 3A–3C

Start with USD 100 for the buyer and USD 20 for the merchant. Hold 50 for one order. Record the order, attempt, authorization, original transfer and leg references.

| Step | Buyer / merchant at participants | Required outcome |
|---|---|---|
| Apply the buyer debit and definitively reject the merchant credit | 50 / 20 | Compensate the original debit. No collection or fulfilment |
| Apply the source reversal, lose its reply and make its status unavailable | 100 / 20 | Keep the original transfer `UNKNOWN` with `REVERSE_DEBIT`. Preserve the full 50 reservation even though participant balances have recovered |
| Restart the recovery worker. Retry confirmation first with the original key, then with a different key for the same order | 100 / 20 | Neither retry creates replacement work. Keep fulfilment blocked while evidence is missing |
| Restore status lookup and resolve the original transfer twice | 100 / 20 | Both resolutions show `REJECTED` after the reversal is proven. Repeating resolution changes no financial effect |
| Inspect the authorization separately and release any eligible remainder | 100 / 20 | Verify zero reserved before permitting a fresh attempt. Keep the failed attempt and reversal linked to the order |

Independently verify one applied debit, zero applied merchant credits and one applied reversal. Require zero net movement on each account, no successful capture journal, zero successful collections, zero fulfilment decisions and zero shipping jobs. Stop before executing another purchase. An unavailable observation makes the result incomplete.

## 8. Non-functional requirements

| ID | Acceptance condition |
| --- | --- |
| NFR-01 Correctness | Zero duplicate financial effects and fulfilment decisions in the required test suite. Verify conservation per currency and exact decimal round trips. |
| NFR-02 Recovery | Interrupt execution before dispatch, after participant processing, after engine commit and after store commit. Restart safely or expose a blocked case with a recovery path. No ambiguous operation may silently disappear. |
| NFR-03 Repeatability | Run each reference scenario three times from fresh fixtures. Require equivalent normalized evidence. Ignore generated identifiers only when their relationships remain equivalent. |
| NFR-04 Isolation | Two parallel CI jobs may reuse order references and keys without sharing state, faults, clocks, cursors or events. Test stale delivery after reset. |
| NFR-05 Data and access | Use synthetic fixtures only. Exclude secrets from traces and exports. Keep operator controls outside merchant access. Reject out-of-scope references. Use wall time for security freshness. |
| NFR-06 Compatibility | Both clients must pass the shared HTTP scenarios without a mandatory SDK. Existing participant conformance, transfer recovery and module-boundary checks must pass. |
| NFR-07 Performance | Publish hardware, dataset, concurrency, throughput, p50/p95/p99 latency, errors and recovery backlog. Agree regression budgets after 3A and before release evaluation. |
| NFR-08 Usability | Observe at least three first-time users. Target a median of 15 minutes or less from installed prerequisites to a verified payment. Report image downloads separately. |
| NFR-09 Operability | A developer must be able to trace an order through intent, attempt, transfer, leg, journal, event and fulfilment evidence. Identify unavailable observations explicitly. |
| NFR-10 Accessibility | Any reference UI must support keyboard completion, visible focus and understandable status changes without relying on colour alone. |

## 9. Traceability and release

| Test group | Requirements | Required evidence |
| --- | --- | --- |
| T1 Setup and portability | FR-01–03, NFR-06, 08, 10 | Clean setup, both clients, adapter substitution, onboarding report and Case F demonstrated via existing engine APIs with labelled harness steps (recording the evidence source per phase: 3A existing APIs → 3B labelled integration fixture → 3C full merchant checkout). |
| T2 Identity and interruption | FR-04–08, NFR-01, 02, 05, 09 | Key conflicts, concurrent attempts, lost ID, restart and original-leg lookup. Verify merchant ownership, command/resource scope, operator separation and original-run isolation (NFR-05). Case F uses a labelled 3B integration fixture (before automatic capture turns on in 3C) to verify interrupted compensation, blocking replacement under both keys until reversal proof and hold release. |
| T3 Checkout and delivery | FR-09–13, NFR-01, 02, 05 | Cases A and B for successful collection, Case F repeated through full merchant checkout (zero fulfilments after compensation), event delivery and cursor ownership (NFR-05), cancellation race, partial capture, event repair and cursor recovery. |
| T4 Returns and statements | FR-14–18, NFR-01, 09 | Cases C (including `businessRef` replay/conflict/distinct-ref cases) and E, disputed capacity and immutable review history. |
| T5 Disputes | FR-19–21, NFR-01, 05 | Case D, deadline boundaries, representment, arbitration and linked adjustments. |
| T6 Replay and operations | FR-22–24, NFR-03–05, 07, 09 | Repeated replay, injected divergence, reset isolation, sanitized exports and performance report. |

Each implementation issue must link its requirement IDs, tests and review evidence. Record pass, fail and incomplete separately. Missing mandatory evidence blocks the corresponding acceptance claim.

Before release, publish the approved SRS, SDD, ADRs, contract changes, reference clients, versioned scenarios, test report, migration and rollback guidance, release notes and known limitations. Run existing regressions and document any scope change through governance.

## 10. Design and release follow-up

- Retain command identities and order references for the recoverable lifetime of the run. Specify archive rules, cursor expiry and the operator recovery procedure in the design document.
- Document the exact deadline tie-breaker and any proposed provisional chargeback policy before implementing dispute decisions. Opening a dispute only reserves capacity.
- Establish measured performance budgets after 3A. Report repeatability and onboarding results against NFR-03 and NFR-08.
- Record the outcome of consultation #450 before scheduling expanded checkout work. Keep hosted checkout, outbound webhooks and manual merchant capture separate from the initial pull-based release.

[Roadmap](../roadmap.md) · [Product vision](https://github.com/mhnuk2007/finsim/pull/446) · [Authorization lifecycle](../architecture/authorizations.md) · [Simulation lifecycle](../architecture/simulation-lifecycle.md) · [Governance](../../GOVERNANCE.md)
