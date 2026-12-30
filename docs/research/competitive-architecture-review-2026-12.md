# FinSim competitive architecture review

**Engineering research · Revision 1.2 · 28 December 2026 · [FinSim main `c19989e`](https://github.com/mhnuk2007/finsim/tree/c19989e0f80db37c06e98d7987d7b00486335713)**

Prepared for the [roadmap consultation #450](https://github.com/mhnuk2007/finsim/issues/450). The recommendations here are proposals for maintainers to evaluate. The project’s existing governance process decides acceptance and timing.

## 1. Decision for maintainers

**Build the smallest end-to-end checkout that proves what happened to the money after a failure.** A merchant should be able to answer three questions from a single test run. Did the banks move funds? Can the original operation be recovered safely? Is the store allowed to ship? Those answers can differ for a legitimate reason. Showing why is FinSim’s most promising differentiator.

FinSim can retain its universal financial sandbox direction while making independently verifiable financial outcomes the focus of its first checkout experiment. The most useful comparison depends on who owns the system under test. Mojaloop is the benchmark for joining a payment scheme. Payment Sandbox is the closest developer workflow competitor for merchant integrations. Finteq PaySim is the best reference for replacing unavailable institutions during testing. neaPay is the strongest of these four references for card-message testing. These are judgments about use cases. They do not rank revenue, speed or adoption.

| If the team needs to… | First tool to evaluate | What FinSim should borrow |
|---|---|---|
| Onboard a participant to a Mojaloop scheme | Mojaloop Testing Toolkit and participant simulator | Versioned participant tests with business-state assertions |
| Debug a merchant’s payment API and webhooks locally | Proxynth Payment Sandbox | A short path from a failed scenario to a reproducible test |
| Test a bank while another bank or the clearing house is unavailable | Finteq Payment Simulator | Explicit active and passive roles, with a record of which systems participated |
| Validate an ISO 8583 host against a particular message profile | neaPay ISO8583 Simulator | Versioned wire profiles, field checks and machine-readable results |
| Trace a lost bank response through resolution and compare actual effects | FinSim today for synthetic transfers, proposed M3 for checkout | A common record tying participant effects to the platform ledger and order outcome |

**Priority.** Keep the Spring modular monolith and PostgreSQL. Deliver reliable recovery evidence before adding another message format, distributed broker or hosted environment. Adopt competitor practices where they improve a specific test. A product’s deployment scale is a poor reason to copy its topology.

### What the review changed

The recommended next deliverable is a report from a real experiment. Start with the existing four-case transfer fixture. Show what each bank actually applied, which platform records survived and where evidence is unavailable. [Section 10](#10-what-to-do-next) describes the rollout.

| Research finding | Design response under review | Proof still needed |
|---|---|---|
| Mojaloop exercises a duplicate timeout alongside a healthy neighbour | [#455 paired transfers](https://github.com/mhnuk2007/finsim/blob/428b813b58b63f1b7100c787a6e69604aa800224/docs/testing/financial-correctness-matrix.md#L64-L81) | Observe B commit before A resumes. Allow safe serialization when both need the same funds. |
| Payment Sandbox isolates replay from its live runtime | [#457 interruption tests](https://github.com/mhnuk2007/finsim/blob/458952c528edcb4d61ece9fc8266fc96ff74e200/docs/testing/m3-test-strategy.md#L147-L172) and [#465 restart proof](https://github.com/mhnuk2007/finsim/blob/264e6930fbe4656ba727413e81b1df7ca569a52a/docs/testing/financial-evidence-report.md#L114-L131) | Kill and restart the intended process with its original work intact. Report replay separately. |
| Finteq distinguishes the institution under test from the simulated peer | [#457 topology](https://github.com/mhnuk2007/finsim/blob/458952c528edcb4d61ece9fc8266fc96ff74e200/docs/testing/m3-test-strategy.md#L34-L47) and [#465 source policy](https://github.com/mhnuk2007/finsim/blob/264e6930fbe4656ba727413e81b1df7ca569a52a/docs/testing/financial-evidence-report.md#L85-L101) | Record each actual process, role, store and source. Active and passive presets remain future work. |
| neaPay describes repeatable message validation | [#458 evidence register](https://github.com/mhnuk2007/finsim/blob/26d449cf0685d4d61653782e8611aff77ad1ec8e/docs/requirements/m3-traceability.md#L160-L202) separates claims by source and check | Demonstrate that a valid protocol exchange can still fail a financial check. ISO adapters remain deferred. |

### Scope and confidence

This is a source and document review. I inspected selected source, test code, fixtures, architecture records and public product material. I did not deploy the systems, run their suites, obtain commercial binaries or benchmark performance. An included test describes intended coverage. A passing run needs its own evidence. “Unverified” means the reviewed sources could not establish the property.

- **Source-backed.** [FinSim main](https://github.com/mhnuk2007/finsim/blob/c19989e0f80db37c06e98d7987d7b00486335713/README.md), [Mojaloop Central Ledger](https://github.com/mojaloop/central-ledger/blob/426ace4cb033ecfaa2eeda71547a68fe8f313610/README.md), [Mojaloop Testing Toolkit](https://github.com/mojaloop/ml-testing-toolkit/blob/b7780f2dfee9b5084ac261eaeb5257cee9b2552b/README.md) and [Proxynth Payment Sandbox](https://github.com/proxynth/payment-sandbox/blob/9a60eeb25ae4efd61613665e087d6a335d629609/README.md). The links pin the revisions examined. Separate repositories may have different release schedules.
- **Vendor-described.** [Finteq PaySim](https://finteq.tech/solutions/paysim/) and the [Finteq product specification](https://finteq.tech/wp-content/uploads/2022/09/PaySim-Product-Brochure.pdf) describe deployment and workflow. For [neaPay](https://neapay.com/iso8583-simulator-payments-transactions.html), indexed vendor documentation was available, but direct retrieval of the full pages failed. Confidence is lower for neaPay. No claim about either vendor’s internal database, locking algorithm or transaction semantics follows from marketing material.
- **Proposed.** The 15 related documentation PRs in the revision index were open at review time. Their acceptance criteria are useful for design assessment. They do not establish shipped behavior.

## 2. FinSim’s current boundary

The [current capability inventory](https://github.com/mhnuk2007/finsim/blob/c19989e0f80db37c06e98d7987d7b00486335713/README.md#L43-L67) covers independent Java, Python, Node.js and Go banks, fault injection, scenario files, a virtual clock, an append-only double-entry ledger, card authorization, ATM simulation and participant verification. The platform is pre-alpha and uses synthetic data. Clearing and settlement are separate roadmap concerns. A completed ledger entry in a simulation does not demonstrate interbank settlement.

**Where state lives.** The API looks up a key within a simulation run and checks request identity in [TransferService](https://github.com/mhnuk2007/finsim/blob/c19989e0f80db37c06e98d7987d7b00486335713/finsim-api/src/main/java/io/github/mhnuk2007/finsim/transfer/TransferService.java#L185-L226). [TransferOrchestrator](https://github.com/mhnuk2007/finsim/blob/c19989e0f80db37c06e98d7987d7b00486335713/finsim-api/src/main/java/io/github/mhnuk2007/finsim/transfer/internal/TransferOrchestrator.java#L446-L503) resolves the original transfer and distinguishes an outstanding reversal from a possible retry of the credit. The bank owns its actual applied leg. The platform owns transfer state and its own postings. The future store would own fulfilment. A trace helps connect these records, but a logged HTTP call cannot establish whether money moved.

**The key demonstration.** Use the [shared ADR 0001 fixture](https://github.com/mhnuk2007/finsim/blob/c19989e0f80db37c06e98d7987d7b00486335713/contract/fixtures/adr0001-unknown-recovery-cases.json) with USD 1,000 at the sender, USD 500 at the recipient and a USD 100 transfer. The initial API outcome is `UNKNOWN` in all four cases. The expected balances below come from the fixture. They are separate from the USD 50 website demo.

| Interruption | Bank balances at uncertainty | Expected resolution in this fixture | Final applied debits / credits |
|---|---|---|---|
| Before debit processing | 1,000 / 500 | Debit absent in this controlled case. Reject the transfer. | 0 / 0 |
| Debit applied, reply lost | 900 / 500 | Confirm the debit, find the credit missing, complete that credit once. | 1 / 1 |
| Before credit processing | 900 / 500 | Recover the original credit using its original identity. | 1 / 1 |
| Credit applied, reply lost | 900 / 600 | Confirm the applied credit. Do not issue it again. | 1 / 1 |

Rows two and three share an interim balance. Rows three and four can present the same timeout to the caller. Neither a balance nor a timeout identifies the correct next action on its own. The fixture’s controlled absence result must not be generalized to an unavailable lookup or a delayed request that could still arrive.

**Evidence limits.** The [Spring integration test](https://github.com/mhnuk2007/finsim/blob/c19989e0f80db37c06e98d7987d7b00486335713/finsim-api/src/test/java/io/github/mhnuk2007/finsim/Adr0001StubBankRecoveryIntegrationTests.java#L94-L137) runs this fixture with HTTP bank stubs and includes [inconclusive lookup and reversal cases](https://github.com/mhnuk2007/finsim/blob/c19989e0f80db37c06e98d7987d7b00486335713/finsim-api/src/test/java/io/github/mhnuk2007/finsim/Adr0001StubBankRecoveryIntegrationTests.java#L230-L306). That is different from observing every language implementation through a process crash. The [limitations guide](https://github.com/mhnuk2007/finsim/blob/c19989e0f80db37c06e98d7987d7b00486335713/docs/known-limitations.md#L13-L35) explains that the platform and participants may have different starting balances and a platform reset can leave external banks untouched. Compare deltas from each system’s own opening positions. The [clock guide](https://github.com/mhnuk2007/finsim/blob/c19989e0f80db37c06e98d7987d7b00486335713/docs/architecture/virtual-clock.md#L87-L95) also distinguishes isolated replay from live CLI execution, which rejects `ADVANCE_TIME`. Record topology, interruption and recovery independently. Existing isolated scenario execution does not establish the proposed M3 recorded replay guarantee.

## 3. Mojaloop — participant integration and ledger discipline

**Closest match for a payment network.** Compare the testing toolkit with FinSim’s conformance suite and the central ledger with FinSim’s financial engine separately. Mojaloop’s hub provides payment infrastructure. Its tools help institutions validate integration with that infrastructure. Testing a party against a simulated peer and running a transfer through a hub are different experiments.

### How it works

- **Participant boundary.** The [toolkit](https://docs.mojaloop.io/technical/technical/ml-testing-toolkit/) lets scheme operators publish rules and tests for financial service providers. The [participant simulator](https://github.com/mojaloop/mojaloop-simulator) exposes a controlled peer. The [rules engine](https://github.com/mojaloop/ml-testing-toolkit/blob/b7780f2dfee9b5084ac261eaeb5257cee9b2552b/documents/RULES_ENGINE.md#L199-L222) separates validation and response behavior and allows a callback, an error or silence. This is a practical way to test a missing reply without waiting for a real partner.
- **Transfer path.** [Hub architecture](https://docs.mojaloop.io/technical/technical/overview/) documents Kafka and MySQL in central services. The [prepare handler](https://github.com/mojaloop/central-ledger/blob/426ace4cb033ecfaa2eeda71547a68fe8f313610/src/handlers/transfers/prepare.js#L222-L296) checks identity and payload hash before deciding how to treat duplicates. Position processing, fulfilment, expiry and settlement have separate responsibilities. Do not equate a hub reservation with a debit already posted by a participant.
- **Concrete regression technique.** The [reserved-timeout unit suite](https://github.com/mojaloop/central-ledger/blob/426ace4cb033ecfaa2eeda71547a68fe8f313610/src/domain/position/timeout-reserved.unit.ts#L72-L148) checks that duplicate expiry events release a position once and that a neighboring transfer still progresses. A correction that suppresses the entire batch would fail this second condition.
- **Settlement boundary.** The [deferred settlement test description](https://github.com/mojaloop/central-ledger/blob/426ace4cb033ecfaa2eeda71547a68fe8f313610/README.md#L185-L277) distinguishes transfers in separate windows, aggregation and retry after contention. It identifies what the test harness excludes. FinSim can use this form of test description before it adds institutional settlement.

### Decision for FinSim

Extend the existing participant verifier with named profiles. Start with status lookup, repeated commands and recovery after loss of a reply. Each profile should declare required observations, the fixture version and the behavior expected when a capability is missing. Publish results by bank implementation and revision. Reserve the term *certification* for a defined scheme with a recognized authority.

Exercise [FC-025a–c](https://github.com/mhnuk2007/finsim/blob/428b813b58b63f1b7100c787a6e69604aa800224/docs/testing/financial-correctness-matrix.md#L64-L81) to check independent progress. The Mojaloop tests motivate a stronger timing check in FinSim. Require payment B to commit while recovery of A is still blocked. This complements [FC-007b](https://github.com/mhnuk2007/finsim/blob/428b813b58b63f1b7100c787a6e69604aa800224/docs/testing/financial-correctness-matrix.md#L49), where two requests share one command and rejecting both would fail the test.

**Trade-off.** A broker can distribute work, but it also adds consumer offsets, redelivery and ordering to the failure model. Preserve transactional work records for M3. Reconsider a broker only if measured queue age, contention or independent scaling needs justify operating another recovery boundary.

## 4. Payment Sandbox — merchant integrations and failure simulation

**Closest match for the merchant developer.** Proxynth offers a Go service with a canonical payment API. Its [declared scope](https://github.com/proxynth/payment-sandbox/blob/9a60eeb25ae4efd61613665e087d6a335d629609/README.md#L324-L377) includes deterministic provider behavior, asynchronous jobs and replay. It deliberately leaves whole banking infrastructure outside its scope. Stripe and Adyen profiles represent simulated behavior, with no implied live connectivity or full provider compatibility.

### How it works

- **A compact runtime.** The [application wiring](https://github.com/proxynth/payment-sandbox/blob/9a60eeb25ae4efd61613665e087d6a335d629609/internal/app/app.go#L107-L180) constructs SQLite repositories for payments, events, scenarios, workflows and jobs. It registers provider profiles, assembles a saga executor and a worker, and records webhook delivery attempts. In the reviewed revision, the runtime workflow executor explicitly resolves the fake provider. A registered provider name by itself does not prove that every endpoint executes through that profile.
- **Two clocks.** The [scheduler](https://github.com/proxynth/payment-sandbox/blob/9a60eeb25ae4efd61613665e087d6a335d629609/internal/scheduler/application/scheduler.go) determines job eligibility from business time and uses an operational clock for acquisition and lease expiry. A [scheduler test](https://github.com/proxynth/payment-sandbox/blob/9a60eeb25ae4efd61613665e087d6a335d629609/internal/scheduler/application/scheduler_test.go#L134-L176) exercises virtual eligibility. This is a useful pattern when a developer freezes a business scenario while a real process needs to recover ownership.
- **HTTP retry semantics.** [The API contract](https://github.com/proxynth/payment-sandbox/blob/9a60eeb25ae4efd61613665e087d6a335d629609/docs/api.md#L37-L41) documents returning the original completed response on equivalent key reuse and a conflict when request data changes. This addresses transport retry. FinSim also needs logical refund identity across *different* keys.
- **An isolated runner.** The [runner](https://github.com/proxynth/payment-sandbox/blob/9a60eeb25ae4efd61613665e087d6a335d629609/internal/replay/application/runner.go#L39-L108) creates a fresh in-memory payment repository, loads initial state and uses the scenario clock for both scheduler time inputs. [Runner tests](https://github.com/proxynth/payment-sandbox/blob/9a60eeb25ae4efd61613665e087d6a335d629609/internal/replay/application/runner_test.go#L17-L112) cover sequencing, workflow execution and command failures. This enables reproducible behavior while excluding live database lease contention and OS crash timing.
- **A documentation nuance.** The [scenario guide](https://github.com/proxynth/payment-sandbox/blob/9a60eeb25ae4efd61613665e087d6a335d629609/docs/scenarios.md#L31-L41) describes the internal replay boundary. The [HTTP guide](https://github.com/proxynth/payment-sandbox/blob/9a60eeb25ae4efd61613665e087d6a335d629609/docs/api.md#L125-L143) and [route registration](https://github.com/proxynth/payment-sandbox/blob/9a60eeb25ae4efd61613665e087d6a335d629609/internal/app/app.go#L187-L221) also expose administrative scenario execution. A developer-facing report should distinguish authenticated execution of a stored case from a stable portable file contract.

### Decision for FinSim

Offer a single case ID that works across the Cockpit, CLI and CI. Let a developer export the exact revision, seed, provider profile, virtual origin, starting state, ordered commands, injected failures and expected effects. Run the same case in two modes. First reproduce the state-machine decision in isolation. Then use independent participant processes to establish whether the financial outcome survives restart. Treat those as separate results.

Keep the proposed merchant inbox and cursor-based delivery for the first release. A merchant can recover missing events through inspection, and the store can persist its inbox and cursor together. A webhook transport would introduce a second delivery mechanism. Add it later only if both transports share event identity, ordering and a tested replay contract. See [FinSim design §8](https://github.com/mhnuk2007/finsim/blob/029887af96fcce0be2c0ff324722d6b7cbdb1a48/docs/design/m3-application-sandbox.md#L330-L352).

**Where FinSim can differentiate.** Make a duplicate delivery visible alongside its applied effect count. A merchant receiving two notifications, a bank receiving two HTTP calls and a ledger recording two settlements are three distinct events. Only the third necessarily establishes duplicate platform settlement.

## 5. Finteq PaySim — whose infrastructure did the test exercise?

**Closest match for bank and clearing-house test coordination.** This is Finteq Payment Simulator, not the similarly named mobile-money fraud dataset. Finteq’s [product description](https://finteq.tech/solutions/paysim/) and [technical brochure](https://finteq.tech/wp-content/uploads/2022/09/PaySim-Product-Brochure.pdf) distinguish two independent choices. Which party is simulated? Who initiates the exchange?

| Simulated role | Initiates traffic | Responds to traffic | What the setup can establish |
|---|---|---|---|
| Partner bank at an automated clearing house (ACH) | Send a test item toward the bank under test | Answer items routed by the ACH | The included ACH can exercise its own validation, routing, billing and settlement processes in a test environment |
| ACH at a bank | Generate incoming work locally | Respond to the bank’s outbound requests | Local bank integration and functional behavior. No proof of connectivity to an external ACH or its settlement process |

**Execution model.** Finteq describes message configuration, relationship mappings and active or passive plans. Passive plans match transaction information such as account or reason code and generate timed responses. Active plans can use configured, uploaded, previously supplied or generated data. The brochure describes retaining the applicable plan with a transaction. This makes a later review of the configured response possible. Retaining a plan alone does not establish that a randomized run is exactly reproducible.

**Decision for FinSim.** Use the proposed execution topology record with one entry per component. Identify who initiates the request, which components are independent processes, which are controlled doubles and which evidence they expose. Show these distinctions in the results, particularly for the [phase-specific Case F proposal](https://github.com/mhnuk2007/finsim/blob/5ddca0e736cda2cb81ca0b80380ae3bbd1c848ec/docs/requirements/m3-application-sandbox.md#L257-L259).

| Suggested execution profile | Evidence the report may claim | Evidence to withhold |
|---|---|---|
| Isolated engine and scripted banks | Repeatable decision logic and expected call sequence | Independent bank balances or process-restart recovery |
| API and separately deployed reference banks | Observed effects on the participating bank builds and platform postings | Merchant fulfilment when the store is absent |
| Proposed M3 store, API, independent banks and separate databases | Recovery, store receipt and shipping evidence for the tested topology | External clearing, real-network connectivity or scheme certification |

**Trade-off.** A profile with no external dependencies is valuable precisely because it is easy to reproduce. A more realistic deployment answers a different question. Keep both, and make the smaller profile incapable of claiming the larger profile’s result. Pin the selected plan and record generated inputs so a subsequent configuration change cannot silently change a replay.

## 6. neaPay — protocol fidelity and regression automation

**Closest match for card host and switch testing.** The vendor describes an [ISO 8583 simulator](https://neapay.com/iso8583-simulator-payments-transactions.html) with configurable message formats, field validation, JavaScript-based behavior and multiple transports. Its [host connection example](https://neapay.com/post/connect-iso8583-acquirer-host-issuer_2.html) describes replacing a simulated party with a host under test. The [automation guide](https://neapay.com/post/how-to-automate-iso-8583-regression-testing-in-a-ci-cd-pipeline_156.html) describes command-line execution, versioned test data, structured reports and a failing exit status. [Scheduled runs](https://neapay.com/post/iso8583-simulator-scheduling-tasks-and-test-regressions_118.html) support repeating regression suites. These are vendor claims from indexed pages. The examined material does not establish internal ledger durability or the exact ordering of persistence and response dispatch.

### What a FinSim adapter should own

1. **Transport and profile.** Select one explicitly versioned synthetic card profile. Define framing, supported message pairs, required and conditional fields, amount representation and correlation rules. A generic ISO label is insufficient for interoperability.
2. **Translation.** Convert a validated request into a canonical FinSim operation. Keep original correlation data and the mapping version alongside the stable operation identity. A link reconnect must not generate another business payment.
3. **Financial execution.** Use the existing authorization or transfer engine. An adapter must never create a second independent ledger or determine that a late response implies a failed payment.
4. **Evidence.** Emit a redacted request/response comparison and a distinct financial outcome. Make malformed messages fail before execution. For an accepted request with a lost reply, retain the operation reference and resolve the original effect.

**Trade-off.** A protocol suite can validate the correct response fields while the backend applies a duplicate debit. A balanced settlement journal can coexist with an invalid response. Give those assertions separate verdicts. If a profile requires semantics the engine cannot express, reject the operation explicitly and require a reviewed domain extension before supporting it. Keep profile implementation downstream of the first reliable checkout. There is no basis here to claim that FinSim supports or certifies an ISO 8583 scheme today.

## 7. What the tools can prove

The matrix compares the primary test boundary established by the evidence. A blank in public documentation does not establish that a vendor lacks a feature.

| Dimension | FinSim | Mojaloop | Payment Sandbox | Finteq PaySim | neaPay |
|---|---|---|---|---|---|
| Primary target | Network recovery and participant behavior | Scheme integration and hub processing | Merchant-to-provider behavior | Bank and ACH participation | Host and switch messages |
| Failure control | Stage-specific faults before or after an effect | Callback rules, duplicate checks and timeout state handling | Deterministic profiles, pending jobs and delivery | Test plans, selected responses and timing | Scripted exchanges and validation |
| Core evidence | Leg status, transfer state, bank deltas, journal | Participant callbacks, positions, settlement windows | Receipt, events, jobs, timeline | Test plan, response and participating ACH reports | Message fields, response comparison, reports |
| Reproducibility | Isolated scenario replay available. Live limits apply. | Configurable test cases. Whole-hub deterministic replay unverified. | Isolated virtual execution with provider inputs | Reusable plans. Exact replay unverified. | Repeatable suites. Financial replay unverified. |
| Unresolved question for a buyer | Which participant builds passed through real restarts? | Which hub components and settlement steps were actually exercised? | Does the result survive process failure outside the runner? | Which ACH and partner systems were actually on the route? | Can a passing message be linked to one applied settlement? |

**Implication.** A useful product comparison must hold the fault location constant. “Drop the response before the bank executes” and “drop it after the bank commits” can look identical on the wire. Only the latter tests whether recovery avoids a second effect.

## 8. Recommended M3 architecture

Use the existing M3 proposals as the starting point. The following is an implementation sequence and a way to verify those proposals. It does not require another competing design document.

### Keep three owners of truth

| Owner | Durable facts | Boundary that must survive a crash |
|---|---|---|
| Store, separate database | Order, original caller key, received events, checkpoint, fulfilment decision and shipping reference | Persist the order before HTTP. Commit the receipt and cursor together. Recover pending work without waiting for redelivery. |
| Commerce module | Intent, attempts, command receipts, binding, logical work, event versions and reservations | In one transaction persist each accepted command with its binding and discoverable work. A lost wakeup must leave the job recoverable. |
| Engine and participants | Engine operation, authorization, transfer legs, bank effects and platform journal | Reconcile the original operation using authoritative evidence. Keep a participant acknowledgement distinct from a confirmed posting. |

[ADR 0010](https://github.com/mhnuk2007/finsim/blob/e1a35de5565f6e352e3cf805a7d9e693f1301c68/docs/adr/0010-durable-financial-operation-identity-and-recovery.md#L31-L56) separates order, command, business reference and execution identity. [ADR 0011](https://github.com/mhnuk2007/finsim/blob/cbacd9bd4d2130a4a776674b9b4d27446884f11a/docs/adr/0011-merchant-payment-intent-and-attempt-lifecycle.md#L132-L140) orders receipt replay before eligibility for a replacement. [ADR 0012](https://github.com/mhnuk2007/finsim/blob/cd35289f92cdb976d8498c52b44d4a90ab754229/docs/adr/0012-commerce-module-boundaries-transaction-management-and-repair.md#L116-L132) describes short transactions and controlled completion. Keep the store on the public contract. A separate test observer may reconcile database evidence without giving application clients direct table access.

### Follow an event all the way to the store

[Proposed ADR 0013, PR #464](https://github.com/mhnuk2007/finsim/blob/40a06de9bd5f108dc97e35538e7f25f1eee3cfb2/docs/adr/0013-transactional-outbox-event-delivery-and-merchant-inbox.md#L62-L80) distinguishes a logical event, one attempt to deliver it, a resource version, a stream position, a store receipt and the resulting business decision. The event history and the current state answer different questions. A successful inventory scan may restore a current order while leaving a gap in the historical record. Record the gap explicitly.

```mermaid
flowchart TD
    A["Commerce transaction commits state and event"] --> B["Store polls its scoped stream"]
    B --> C["Store commits receipt and checkpoint together"]
    C --> D["Worker inspects the current collection"]
    D --> E{"Eligible to fulfil?"}
    E -->|Yes| F["Commit one decision and stable shipping job"]
    E -->|No| G["Block or inspect unresolved work"]
    F --> H["Observe the receiver independently"]
```

**Two concrete acceptance exercises.** Commit the receipt and checkpoint at 1042, kill the process before the decision, then restart with no redelivery. The pending receipt must be discovered. In a separate run expire the cursor, fix the recovery boundary at 500, commit events 501–505 during the inventory scan, then interrupt the scan. Require durable coverage before advancing the checkpoint. All five events must remain recoverable without duplicate decisions. See [decisions 11–12](https://github.com/mhnuk2007/finsim/blob/40a06de9bd5f108dc97e35538e7f25f1eee3cfb2/docs/adr/0013-transactional-outbox-event-delivery-and-merchant-inbox.md#L207-L229), [resynchronization](https://github.com/mhnuk2007/finsim/blob/40a06de9bd5f108dc97e35538e7f25f1eee3cfb2/docs/adr/0013-transactional-outbox-event-delivery-and-merchant-inbox.md#L279-L287) and the [worked examples](https://github.com/mhnuk2007/finsim/blob/40a06de9bd5f108dc97e35538e7f25f1eee3cfb2/docs/adr/0013-transactional-outbox-event-delivery-and-merchant-inbox.md#L449-L456).

**Scenario F.** Pair event checks EV-041 and EV-050 with financial check FC-024. A missing PAID event alone cannot prove that no credit was applied. Measure participant effects, the protected hold, the logical event count, decisions and shipping jobs separately. A store’s current state cannot reconstruct every past delivery. Verify receipt history where the test requires it.

### Walk a crash through the design

1. **Admit.** Validate scope and canonical input. Return an equivalent existing receipt before evaluating a new action. For a fresh confirmation against a cleared rejection, require the current version or the specific rejected predecessor. An old competing request must never start a new attempt merely because the first one finished.
2. **Claim.** Select due work, record owner and epoch, then commit. Acquiring a row does not authorize capture. Recheck cancellation, run, generation and step in a short dispatch-preparation transaction. Record that dispatch may occur before making the external call.
3. **Interrupt.** Kill the worker after engine commit but before local completion. Start its replacement with the original binding. A missing response leaves the outcome uncertain. Never allocate a new engine key to repair it.
4. **Observe.** On `Found`, inspect and repair. On `Unavailable`, preserve reservations and retry observation within bounds. On `Conflict`, stop and investigate. On `NotFound`, require original identity, atomic recognition, downstream deduplication and no bypass of unresolved effects. Otherwise block. See [lookup semantics and safe execution](https://github.com/mhnuk2007/finsim/blob/e1a35de5565f6e352e3cf805a7d9e693f1301c68/docs/adr/0010-durable-financial-operation-identity-and-recovery.md#L64-L103) and [design §7](https://github.com/mhnuk2007/finsim/blob/029887af96fcce0be2c0ff324722d6b7cbdb1a48/docs/design/m3-application-sandbox.md#L290-L319).
5. **Complete.** Recheck authority and evidence before committing the transition, event, successor work and disposition together. In a separate fencing experiment, pause a worker, transfer ownership after lease expiry and resume the stale worker. Verify it can commit none of these. A terminated process cannot be resumed. Include the [CM-041 interruption](https://github.com/mhnuk2007/finsim/blob/cd35289f92cdb976d8498c52b44d4a90ab754229/docs/adr/0012-commerce-module-boundaries-transaction-management-and-repair.md#L379) and the [rollback rehearsal](https://github.com/mhnuk2007/finsim/blob/c40c461a75321681de1bf0b624b927541b863f32/docs/architecture/transition-plan.md#L199-L205) in independent tests.
6. **Deliver.** Have the store recover a committed inbox receipt after restart. Inspect current collection state before shipping. A refund can still race with the store’s local decision. Exercise the [last-observed-version policy](https://github.com/mhnuk2007/finsim/blob/029887af96fcce0be2c0ff324722d6b7cbdb1a48/docs/design/m3-application-sandbox.md#L344-L352), including cancellation of queued work and manual review of uncertain external dispatch.

**Clock decision.** Borrow Payment Sandbox’s separation of time sources but preserve FinSim’s own policy. [ADR 0012 §15](https://github.com/mhnuk2007/finsim/blob/cd35289f92cdb976d8498c52b44d4a90ab754229/docs/adr/0012-commerce-module-boundaries-transaction-management-and-repair.md#L243-L245) assigns lease expiry, retry scheduling and backoff to operational time. Use simulated time for financial rules such as hold expiry. Test both directions. A frozen simulation must permit lease recovery, and advancing a financial deadline must never transfer ownership.

### The demonstration that should lead M3

In [Scenario F](https://github.com/mhnuk2007/finsim/blob/458952c528edcb4d61ece9fc8266fc96ff74e200/docs/testing/m3-test-strategy.md#L132-L145), buyer and merchant begin at USD 100 and 20. Hold 50. Debit the buyer, refuse the merchant credit, apply the reversal and suppress the response. Balances return to 100 and 20. The platform must still report unresolved reversal and protect the 50 hold. No fulfilment is eligible.

Restart in the same run, retry confirmation with the original key and then a different key, restore status lookup and resolve twice. Verify exactly one debit, one reversal, zero successful merchant credits, zero successful capture journals, collections, logical PAID events, fulfilment decisions or shipping jobs. Inspect the authorization independently and clear the remaining hold before allowing an intentional retry. **The most important screen is the one where the money is back but recovery is still incomplete.** It explains why an apparently correct balance cannot authorize the next action.

## 9. Proof plan and delivery gates

These are proposed experiments. No pass rate, latency result or competitor benchmark is claimed. The [matrix](https://github.com/mhnuk2007/finsim/blob/428b813b58b63f1b7100c787a6e69604aa800224/docs/testing/financial-correctness-matrix.md) describes **41 checks in 26 families**. The [traceability proposal](https://github.com/mhnuk2007/finsim/blob/26d449cf0685d4d61653782e8611aff77ad1ec8e/docs/requirements/m3-traceability.md#L130-L158) separates 25 inherited M2 branches, 12 M3 branches and four supplemental transfer checks. The additions leave the existing M2 exit list in [transition plan #456](https://github.com/mhnuk2007/finsim/pull/456) unchanged. Owners below are suggested responsibilities.

| Gate and owner | Experiment | Evidence required to advance |
|---|---|---|
| M2 · participant and API teams | FC-007b with simultaneous initial requests. Exercise FC-020 with excess decimal precision. | One completed transfer for the shared key, one debit and one credit, balanced postings, original replay identity and zero effects for invalid precision. Record exact request representation. |
| Supplemental · transfer and recovery teams | FC-025a–c and FC-026 on separate fixtures. Repeat resolution and original-key replay. | Causal proof of progress on healthy routes, preserved uncertainty on unavailable routes, exact deltas and one legal shared-account outcome. |
| M2 · recovery team | FC-010a process kill after a remote effect, before finalization. Retry with a fresh process and preserved storage. | Original leg identities, no duplicate effect, exactly one capture journal and rejected stale completion. Separate a stub result from an independently observed participant result. |
| 3A · client teams | Run A, B and F through the same fixture revision from Spring Boot and Python. | Both clients produce equivalent normalized evidence. Identify all scripted steps. Mutate one debit, a whole balanced journal and one account target separately. Each comparison must fail for the correct reason. |
| 3B · commerce and engine | FC-022, FC-024, competing confirmations, alias drift, crash before wakeup and CM-041. | Original binding survives or remains safely blocked. Verify no effect on replacement account B. Use a labelled integration fixture before automatic collection. Require real restart evidence before claiming readiness for automatic capture. Check merchant, operation, operator and run boundaries. |
| 3C · store and events | Full checkout for A, B and F. Exercise FC-011b–d with duplicate, delayed and missing deliveries. | One permitted decision for a paid order and none for F. Check cursor ownership, crash recovery and the delayed refund race. Inspect receiver-side effects separately. |
| 3D–3E · reconciliation | FC-013, FC-021 and FC-023. Repeat the return with a different key. Reimport the independent statement. Introduce replay divergence. | After collecting 50 and refunding 15, the same return leaves 35. Changed amount conflicts. A second independent 15 leaves 20. Reimport is inert. Divergence identifies the first mismatch. |

**Minimum test record.** Capture the code and fixture revisions, source of each observation, topology, participant versions, run and generation, seed, relevant time changes, fault location, command and operation references, before/after balances, applied counts, journal deltas, open holds, event versions and fulfilment count. Link the first failing run even after a successful rerun. Follow the proposed register’s precedence. Start at UNRUN, mark missing evidence INCOMPLETE, let any observed contradiction produce FAIL and require all applicable evidence for PASS.

**Performance check.** Use the same fixture, machine, worker count, connection pool and injected bank delay before and after a change. Record throughput, p50/p95/p99 response times, queue age, connection hold time and unrelated payment progress. Hold a bank reply open at a known barrier and verify that no commerce transaction spans the wait. Set the budget from measured baseline runs. Faster acknowledgements cannot compensate for lost recovery work.

### A fair competitor evaluation

Give each product the same synthetic business objective and ask an operator to reproduce a successful payment, a lost response after application, a duplicate delivery and a restart. Keep the fault point fixed. Record setup time to first repeatable result, manual steps per replay, independent effects visible and time to diagnose the first mismatch. If the product models only a message exchange, record financial verification as outside the tested scope. Do not award or subtract a correctness result that the setup cannot observe.

| Product | Ask for this demonstration before making a stronger claim |
|---|---|
| Mojaloop | Repeat a timed-out reservation alongside a healthy transfer. Show the difference between a toolkit callback assertion, position evidence and settlement-window inclusion. |
| Payment Sandbox | Execute an isolated case, then stop the live service after a scheduled job is acquired. Recover from the same database and compare event and receiver counts. |
| Finteq | Run one plan with a simulated ACH, then with a simulated partner at an ACH. Identify which settlement records exist only in the second setup. |
| neaPay | Keep a valid response profile but duplicate an instruction downstream. Show whether the test detects a second applied debit or needs an external observer. |
| FinSim | Run the four existing timeout cases, then the proposed compensated-but-unresolved checkout. Publish the first missing or contradictory observation by source. |

## 10. What to do next

**First engineering slice.** Produce a versioned execution report from the existing four-case fixture. Start with the Spring stub test, add a separate run using two independently deployed reference banks, then rotate through the four bank implementations. Show the same case identifier, opening balances and applied-effect counts side by side. Make missing observations visible before adding a new Cockpit feature.

**Second slice.** Add participant profiles and the paired-transfer negative check. Reuse the report in 3A across both merchant clients. Demand a real restart in 3B before allowing 3C automatic capture. This turns the architecture proposals into falsifiable tests.

**Defer until justified.** A broker needs measured scaling pressure. A second transport needs a defined consumer. A card-message adapter needs a named profile and test partner. Under [roadmap consultation #450](https://github.com/mhnuk2007/finsim/issues/450), keep institutional clearing and settlement in proposed M6. Treat ISO 8583 and ISO 20022 adapters as later interoperability candidates pending a named profile and partner. Keep Kafka and independent internal services contingent on measured scaling needs. None is a prerequisite for the proposed checkout demonstration.

**Positioning to test with users.** “When a bank processes a payment but the reply disappears, FinSim helps you see which effects occurred, recover the original operation and check that recovery did not move money twice.”

### How the proposals translate research into checks

**#455 · Recovery and independent progress.** [Matrix v1.1](https://github.com/mhnuk2007/finsim/blob/428b813b58b63f1b7100c787a6e69604aa800224/docs/testing/financial-correctness-matrix.md#L64-L81) defines four supplemental checks. Use the identifiers below in place of the tentative numbering from Revision 1.1. FC-026 now denotes contention for shared funds. Stale ownership remains an ADR 0012 obligation.

For FC-025a–c start with two separate sender and recipient pairs holding USD 100 and 20 per pair. Send 50 on A and 30 on B. Lose A’s credit reply after application. Gate every path that can confirm A’s credit. Race two recovery requests for A, then start B after witnessing the blocked lookup. Require B to commit **before releasing A**. Record the causal markers, wait budget, pool capacity and lock ownership. Always release the barrier during cleanup. A broken observation mechanism leaves the claim incomplete absent a proven contradiction.

After recovery verify A ends at 50/70 and B at 70/50. Require one applied debit, one applied credit, zero reversals and one settlement per transfer. Check again after repeated resolution and terminal replay. A balanced duplicate journal fails.

| Current ID | Fixture | Independent assertion |
|---|---|---|
| FC-025a | Independent routes with A’s response held | Witness B commit before A resumes. Require A to complete once after release. |
| FC-025b | Disjoint accounts at one institution | Scope the fault to A, outside shared fixture locks. Verify B progresses without institution-wide serialization. |
| FC-025c | Separate route with A’s credit status unavailable | Preserve UNKNOWN / RETRY_CREDIT through retry exhaustion while B completes. Restore lookup and verify A completes once without replacement or speculative reversal. |
| FC-026 | One USD 70 sender and two recipients starting at 20 each | Race requests for 50 and 30 with no fees or overdraft. Allow serialization. Require one completion, one definitive rejection, one settlement and no additional effects after replay. |

For FC-026 compare the whole tuple (winner, source, recipient A, recipient B) against **(A, 20, 70, 20)** or **(B, 40, 20, 50)**. Force each winner in a separate schedule, then run a free race. As a negative control, A winning with 40 remaining must fail even when the simple checks pass. Recompute [SHARED_ACCOUNT_SINGLE_WINNER revision 1](https://github.com/mhnuk2007/finsim/blob/264e6930fbe4656ba727413e81b1df7ca569a52a/docs/testing/financial-evidence-report.md#L145-L161) from the debit identity, outcomes, currency and balances. Verify the recipient postings separately.

Ordinary transfers have no card hold. Verify any protected reservation in a separate checkout fixture. Reuse [CM-017–020 and CM-041](https://github.com/mhnuk2007/finsim/blob/cd35289f92cdb976d8498c52b44d4a90ab754229/docs/adr/0012-commerce-module-boundaries-transaction-management-and-repair.md#L355-L379) for ownership changes and [CM-024](https://github.com/mhnuk2007/finsim/blob/cd35289f92cdb976d8498c52b44d4a90ab754229/docs/adr/0012-commerce-module-boundaries-transaction-management-and-repair.md#L362) and [ADR 0010](https://github.com/mhnuk2007/finsim/blob/e1a35de5565f6e352e3cf805a7d9e693f1301c68/docs/adr/0010-durable-financial-operation-identity-and-recovery.md#L94-L103) for the case where a delayed original request arrives after an empty lookup.

**#457 · What a run proves.** The [execution topology](https://github.com/mhnuk2007/finsim/blob/458952c528edcb4d61ece9fc8266fc96ff74e200/docs/testing/m3-test-strategy.md#L34-L47) describes each dimension separately. A conformance exercise can restart a real service that calls two HTTP stubs running in another process. Its result applies only to the observed arrangement.

| Dimension | Record for each execution |
|---|---|
| Objective | Transfer recovery, participant conformance, merchant delivery or replay comparison. Include the case and profile revisions. |
| Environment | Every component and role, system under test, implementation revision, process and storage identity, reset behavior, enabled capabilities and shared dependencies. Record whether each initiates, responds, observes or combines roles. |
| Inputs | Fixture digest, seed, decision log, starting balances, original run, generation, virtual-time origin, commands and applicable fault profiles. |
| Disruption | None, simulated interruption or actual termination. For a restart, capture the committed barrier, old and new process incarnations, continuity of the original store and original financial identity. |
| Evidence origin | Independent participant, platform, merchant, receiver or controlled probe. Label replayed observations as historical. Preserve provenance separately for each assertion. |

A successful replay cannot satisfy the restart gate. A restarted platform connected to two in-memory banks supports claims only about the processes that were actually interrupted and the state that survived. A platform reset creates a different experiment. See [lifecycle limits](https://github.com/mhnuk2007/finsim/blob/c19989e0f80db37c06e98d7987d7b00486335713/docs/known-limitations.md#L73-L81).

**#458 · From requirement to evidence.** The [register](https://github.com/mhnuk2007/finsim/blob/26d449cf0685d4d61653782e8611aff77ad1ec8e/docs/requirements/m3-traceability.md#L160-L202) supports 24 functional and 10 non-functional requirements. Freeze the required branches, clients and topology combinations before running. Link each attempt to a versioned report and the specific claims it supports.

| Group | Minimum content |
|---|---|
| Identity | Report schema, candidate and test revisions, case and branch ID, unique execution ID, attempt number, omit `priorExecutionId` on attempt 1 and require the immediately preceding execution ID on every retry. |
| Expectation | Separate fixture reference and expected values. Freeze required observations before execution. Do not let the component being tested decide which checks apply. |
| Observation | Source component, scope, barrier, operation and leg identifiers, currency, exact values, effect count and evidence reference. Missing observations remain absent with a reason. Never default them to zero. |
| Evaluation | Each invariant with expected and observed values, result and reason. Include per-account signed deltas, hold, journal count, business decision and receiver evidence as applicable. |
| Artifacts | Sanitized report and CI run links, fixture digest, first divergence, interruption proof and reproduction instructions. Preserve the first failure after retries. |

**#465 · Financial evidence report v1.** The [specification](https://github.com/mhnuk2007/finsim/blob/264e6930fbe4656ba727413e81b1df7ca569a52a/docs/testing/financial-evidence-report.md), [Draft 2020-12 schema](https://github.com/mhnuk2007/finsim/blob/264e6930fbe4656ba727413e81b1df7ca569a52a/contract/testing/financial-evidence-report-v1.schema.json) and [four illustrative reports](https://github.com/mhnuk2007/finsim/tree/264e6930fbe4656ba727413e81b1df7ca569a52a/contract/testing/examples) describe a proposed format. Each executed-case illustration covers 38 financial and business checks plus five protected-record checks for a subset of FC-024. No actual execution is claimed. Even the PASS illustration cannot close FC-024.

1. **Validate raw input.** Reject duplicate keys and noncanonical integer tokens before numeric conversion. A debit count of `1.0000000000000001` can otherwise round to one before schema validation. Keep money in exact eight-place strings.
2. **Verify authority.** The driver sends commands and injects faults. A separate collector only reads authorized observations. Verify artifact origin, producer and immutable revision. Reject invalid submissions outside the four verdicts. Record evaluator and ruleset versions so reviewers can recompute the result.
3. **Interpret missing proof.** A protected record proven lost after restart means FAIL. A record the observer could not read means INCOMPLETE unless another fact proves a contradiction. An observed UNKNOWN is a real financial state and can satisfy an interim check. A missing reading cannot prove zero effects.
4. **Select attempts explicitly.** Only eligible `EXECUTION_EVIDENCE` can establish execution. Among a valid nonempty selection, any FAIL dominates, all UNRUN stays UNRUN, all PASS passes and every other mixture is INCOMPLETE. Never combine favorable observations across attempts. Record the selection policy and the disposition of earlier failures before promotion.

```mermaid
flowchart TD
    A["Approved plan and fixture"] --> B["Run with declared topology"]
    B --> C["Collect independent facts"]
    C --> D{"Valid report and bindings?"}
    D -->|No| E["Exclude and retain diagnostics"]
    D -->|Yes| F["Recompute checks and group rules"]
    A --> F
    F --> G["Record attempt verdict"]
    G --> H["Select eligible attempt per branch"]
    H --> I["Review earlier failures before promotion"]
```

### From four cases to 48 cross-language experiments

The shared [ADR 0001 cases](https://github.com/mhnuk2007/finsim/blob/c19989e0f80db37c06e98d7987d7b00486335713/contract/fixtures/adr0001-unknown-recovery-cases.json) map to [FC-002a, FC-002b, FC-003a and FC-003b](https://github.com/mhnuk2007/finsim/blob/428b813b58b63f1b7100c787a6e69604aa800224/docs/testing/financial-correctness-matrix.md#L30-L33). Use the exact fixture version and opening balances. A different participant seed requires a separately labelled fixture with recalculated expectations.

1. **Stub run.** The [existing test](https://github.com/mhnuk2007/finsim/blob/c19989e0f80db37c06e98d7987d7b00486335713/finsim-api/src/test/java/io/github/mhnuk2007/finsim/Adr0001StubBankRecoveryIntegrationTests.java#L184-L229) checks status-call order, account balances and applied counts before terminal replay. After replay it checks identity, state and balances. Capture counts and operation-specific postings again after replay, per case. A final run-level ledger audit cannot reveal every duplicate that balances.
2. **Independent pair.** Repeat with Java sending to Python using fresh synthetic accounts. Collect separate participant records. The [current live CLI](https://github.com/mhnuk2007/finsim/blob/c19989e0f80db37c06e98d7987d7b00486335713/finsim-cli/src/main/java/io/github/mhnuk2007/finsim/cli/ScenarioCommand.java#L255-L299) records skipped balance checks and returns an incomplete exit status if needed. Do not treat an unobserved balance as a passing assertion.
3. **Directed rotation.** Run Java → Python → Node.js → Go → Java as four distinct pairs, four cases each. Those 16 executions are a subset of the 48. Expand to every ordered pair of distinct implementations, four choices for sender and three choices for receiver. Four cases yield 48 baseline experiments. Count additional restart and fault variants separately.
4. **Optional same-language extension.** Add four pairs of separate instances using the same language on each side. Four cases per pair add 16 to the 48, for **64** independent pairing experiments. Stubs, merchant runs, contention and process interruption remain outside both totals. Measure cost before making the [full matrix](https://github.com/mhnuk2007/finsim/blob/458952c528edcb4d61ece9fc8266fc96ff74e200/docs/testing/m3-test-strategy.md#L231-L236) mandatory in CI.
5. **Restart evidence.** Kill the intended process at a confirmed boundary, preserve durable stores, recover the original identity and compare effects. A replay from a new fixture cannot fill this cell. Keep a failed first attempt alongside any rerun.

### Conformance and configuration

Keep behavior profiles and conformance profiles separate. A versioned LOST_CREDIT_REPLY preset describes what to inject and must show its expanded fault configuration. A RECOVERY_V1 profile specifies what a participant must demonstrate. Declare missing capabilities explicitly. A verifier may exercise synthetic accounts, so keep that active driver separate from the read-only collector.

One concrete consistency issue surfaced during source review. [ParticipantVerifier](https://github.com/mhnuk2007/finsim/blob/c19989e0f80db37c06e98d7987d7b00486335713/finsim-cli/src/main/java/io/github/mhnuk2007/finsim/cli/ParticipantVerifier.java#L67-L94) schedules eight phases, but [the CLI](https://github.com/mhnuk2007/finsim/blob/c19989e0f80db37c06e98d7987d7b00486335713/finsim-cli/src/main/java/io/github/mhnuk2007/finsim/cli/FinSimCli.java#L374-L396) prints a fixed success count of seven. Derive the count from the phase list. Test text and JSON against the same passing fixture and verify that a skipped required phase cannot become PASS. Retain the [existing Hurl contract suite](https://github.com/mhnuk2007/finsim/blob/c19989e0f80db37c06e98d7987d7b00486335713/contract/conformance/README.md) as an independent check. This discrepancy concerns reporting. It does not establish that a phase was skipped during execution.

### Implications for later proposals

Treat the following as subjects for consultation. A lifecycle design should define which components restart or reset and how old work is fenced. A returns design should test shared capacity under contention. Statements need provenance. Disputes need independent progress and immutable decision links. Recorded replay should preserve topology and show the first financial divergence without live dispatch. Introduce a separate evidence or conformance ADR only if a new public contract, authority boundary or compatibility obligation requires one. No future ADR number is reserved by this memo.

### Proposal inventory

This dated inventory covers 15 open proposals on separate branches. Four describe foundations, six cover requirements, design, transition and verification, four propose architectural decisions, and #465 specifies the evidence format. The links pin the revisions reviewed. Approval and implementation remain separate steps.

| Discussion | Subject | Reviewed snapshot |
|---|---|---|
| [#445](https://github.com/mhnuk2007/finsim/pull/445) | add the FinSim financial and engineering glossary | [`ea3a397`](https://github.com/mhnuk2007/finsim/commit/ea3a39798693d9af3ef898a8be17e140ab7fb518) |
| [#446](https://github.com/mhnuk2007/finsim/pull/446) | define the FinSim product vision and first checkout experiment | [`a8e6548`](https://github.com/mhnuk2007/finsim/commit/a8e6548846986fe6c0af3b8531ba5ee420acf466) |
| [#447](https://github.com/mhnuk2007/finsim/pull/447) | define financial relationships and recovery invariants | [`e770764`](https://github.com/mhnuk2007/finsim/commit/e770764ceb4331aaed8c3ca21d2840ea444dd762) |
| [#448](https://github.com/mhnuk2007/finsim/pull/448) | define the application sandbox architecture and recovery tests | [`0c937ad`](https://github.com/mhnuk2007/finsim/commit/0c937ad0866352899137861760cee4c9ec0690e5) |
| [#451](https://github.com/mhnuk2007/finsim/pull/451) | define the M3 application sandbox SRS | [`5ddca0e`](https://github.com/mhnuk2007/finsim/commit/5ddca0e736cda2cb81ca0b80380ae3bbd1c848ec) |
| [#452](https://github.com/mhnuk2007/finsim/pull/452) | define the M3 application sandbox and recovery design | [`029887a`](https://github.com/mhnuk2007/finsim/commit/029887af96fcce0be2c0ff324722d6b7cbdb1a48) |
| [#455](https://github.com/mhnuk2007/finsim/pull/455) | define the financial correctness regression matrix | [`428b813`](https://github.com/mhnuk2007/finsim/commit/428b813b58b63f1b7100c787a6e69604aa800224) |
| [#456](https://github.com/mhnuk2007/finsim/pull/456) | plan staged application sandbox migration, rollback and acceptance gates | [`c40c461`](https://github.com/mhnuk2007/finsim/commit/c40c461a75321681de1bf0b624b927541b863f32) |
| [#457](https://github.com/mhnuk2007/finsim/pull/457) | define M3 test strategy and financial evidence gates | [`458952c`](https://github.com/mhnuk2007/finsim/commit/458952c528edcb4d61ece9fc8266fc96ff74e200) |
| [#458](https://github.com/mhnuk2007/finsim/pull/458) | trace M3 requirements to design, tests and release evidence | [`26d449c`](https://github.com/mhnuk2007/finsim/commit/26d449cf0685d4d61653782e8611aff77ad1ec8e) |
| [#459](https://github.com/mhnuk2007/finsim/pull/459) | propose durable financial operation identity and recovery (ADR 0010) | [`e1a35de`](https://github.com/mhnuk2007/finsim/commit/e1a35de5565f6e352e3cf805a7d9e693f1301c68) |
| [#460](https://github.com/mhnuk2007/finsim/pull/460) | propose merchant payment intent and attempt lifecycle (ADR 0011) | [`cbacd9b`](https://github.com/mhnuk2007/finsim/commit/cbacd9bd4d2130a4a776674b9b4d27446884f11a) |
| [#461](https://github.com/mhnuk2007/finsim/pull/461) | propose commerce module boundaries, transaction management and repair (ADR 0012) | [`cd35289`](https://github.com/mhnuk2007/finsim/commit/cd35289f92cdb976d8498c52b44d4a90ab754229) |
| [#464](https://github.com/mhnuk2007/finsim/pull/464) | propose transactional outbox, event delivery and merchant inbox (ADR 0013) | [`40a06de`](https://github.com/mhnuk2007/finsim/commit/40a06de9bd5f108dc97e35538e7f25f1eee3cfb2) |
| [#465](https://github.com/mhnuk2007/finsim/pull/465) | financial evidence report v1, JSON Schema and four Scenario F illustrations | [`264e693`](https://github.com/mhnuk2007/finsim/commit/264e6930fbe4656ba727413e81b1df7ca569a52a) |

### Source and revision index

The linked source itself is the reference for each finding. The external products were examined at independent snapshots, without any assumption of release compatibility.

- **FinSim.** [Main implementation](https://github.com/mhnuk2007/finsim/blob/c19989e0f80db37c06e98d7987d7b00486335713/README.md), [lifecycle coordination](https://github.com/mhnuk2007/finsim/blob/c19989e0f80db37c06e98d7987d7b00486335713/docs/architecture/simulation-lifecycle.md), [roadmap](https://github.com/mhnuk2007/finsim/blob/c19989e0f80db37c06e98d7987d7b00486335713/docs/roadmap.md) and [known limitations](https://github.com/mhnuk2007/finsim/blob/c19989e0f80db37c06e98d7987d7b00486335713/docs/known-limitations.md).
- **Proposed scope.** [#451 requirements](https://github.com/mhnuk2007/finsim/blob/5ddca0e736cda2cb81ca0b80380ae3bbd1c848ec/docs/requirements/m3-application-sandbox.md), [#452 design](https://github.com/mhnuk2007/finsim/blob/029887af96fcce0be2c0ff324722d6b7cbdb1a48/docs/design/m3-application-sandbox.md), [#455 financial matrix](https://github.com/mhnuk2007/finsim/blob/428b813b58b63f1b7100c787a6e69604aa800224/docs/testing/financial-correctness-matrix.md), [#456 migration](https://github.com/mhnuk2007/finsim/blob/c40c461a75321681de1bf0b624b927541b863f32/docs/architecture/transition-plan.md), [#457 test strategy](https://github.com/mhnuk2007/finsim/blob/458952c528edcb4d61ece9fc8266fc96ff74e200/docs/testing/m3-test-strategy.md), [#458 traceability](https://github.com/mhnuk2007/finsim/blob/26d449cf0685d4d61653782e8611aff77ad1ec8e/docs/requirements/m3-traceability.md), [#459 identity](https://github.com/mhnuk2007/finsim/blob/e1a35de5565f6e352e3cf805a7d9e693f1301c68/docs/adr/0010-durable-financial-operation-identity-and-recovery.md), [#460 attempts](https://github.com/mhnuk2007/finsim/blob/cbacd9bd4d2130a4a776674b9b4d27446884f11a/docs/adr/0011-merchant-payment-intent-and-attempt-lifecycle.md), [#461 transaction boundaries](https://github.com/mhnuk2007/finsim/blob/cd35289f92cdb976d8498c52b44d4a90ab754229/docs/adr/0012-commerce-module-boundaries-transaction-management-and-repair.md), [#464 event delivery](https://github.com/mhnuk2007/finsim/blob/40a06de9bd5f108dc97e35538e7f25f1eee3cfb2/docs/adr/0013-transactional-outbox-event-delivery-and-merchant-inbox.md) and [#465 evidence contract](https://github.com/mhnuk2007/finsim/blob/264e6930fbe4656ba727413e81b1df7ca569a52a/docs/testing/financial-evidence-report.md).
- **Mojaloop.** [Hub reference](https://docs.mojaloop.io/technical/technical/overview/), [toolkit rules](https://github.com/mojaloop/ml-testing-toolkit/blob/b7780f2dfee9b5084ac261eaeb5257cee9b2552b/documents/RULES_ENGINE.md), [central ledger](https://github.com/mojaloop/central-ledger/blob/426ace4cb033ecfaa2eeda71547a68fe8f313610/README.md), [timeout implementation](https://github.com/mojaloop/central-ledger/blob/426ace4cb033ecfaa2eeda71547a68fe8f313610/src/domain/position/timeout-reserved.js) and [duplicate expiry tests](https://github.com/mojaloop/central-ledger/blob/426ace4cb033ecfaa2eeda71547a68fe8f313610/src/domain/position/timeout-reserved.unit.ts).
- **Payment Sandbox.** [Architecture decisions](https://github.com/proxynth/payment-sandbox/blob/9a60eeb25ae4efd61613665e087d6a335d629609/docs/architecture/README.md), [server wiring](https://github.com/proxynth/payment-sandbox/blob/9a60eeb25ae4efd61613665e087d6a335d629609/internal/app/app.go), [provider model](https://github.com/proxynth/payment-sandbox/blob/9a60eeb25ae4efd61613665e087d6a335d629609/docs/providers.md), [scheduler](https://github.com/proxynth/payment-sandbox/blob/9a60eeb25ae4efd61613665e087d6a335d629609/internal/scheduler/application/scheduler.go), [runner](https://github.com/proxynth/payment-sandbox/blob/9a60eeb25ae4efd61613665e087d6a335d629609/internal/replay/application/runner.go) and [API contract](https://github.com/proxynth/payment-sandbox/blob/9a60eeb25ae4efd61613665e087d6a335d629609/docs/api.md).
- **Finteq.** [Product overview](https://finteq.tech/solutions/paysim/) and [PaySim brochure](https://finteq.tech/wp-content/uploads/2022/09/PaySim-Product-Brochure.pdf). **neaPay.** [Simulator](https://neapay.com/iso8583-simulator-payments-transactions.html), [connection example](https://neapay.com/post/connect-iso8583-acquirer-host-issuer_2.html), [scheduled regressions](https://neapay.com/post/iso8583-simulator-scheduling-tasks-and-test-regressions_118.html) and [CI workflow](https://neapay.com/post/how-to-automate-iso-8583-regression-testing-in-a-ci-cd-pipeline_156.html).

### Revision history

| Date | Revision | Scope |
|---|---|---|
| 2026-12-28 | 1.0 | Comparative architecture review of four products and nine M3-related proposals |
| 2026-12-28 | 1.1 | Added foundation PR inventory, ADR 0013, paired recovery and progress checks, execution dimensions, financial evidence outline and a staged four-bank experiment plan |
| 2026-12-28 | 1.2 | Reconciled 15 proposals, replaced tentative cases with FC-025a–c and FC-026, separated restart from fencing, added evidence evaluation and distinguished the 48-run baseline from the optional 64-run extension |
