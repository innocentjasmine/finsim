# FinSim — Open-Source Financial Simulation Platform

**A universal financial sandbox for developers.**

*Any application. Any payment. Zero real money.*

> **Product vision · December 27, 2026**
> This is FinSim’s long-term product identity. During Milestone 2, FinSim continues to describe its current release as a pre-alpha financial network simulator. The [README](../README.md) and [API catalogue](api-catalogue.md) describe what you can use today.

## Vision

Every developer should be able to build, test and explain financial workflows without moving real money, obtaining bank credentials or connecting to a live payment provider.

Starting FinSim should be as straightforward as starting a local database. A developer building a store should be able to accept a synthetic payment without configuring a single bank. A developer studying interbank settlement should be able to build a network of institutions and follow their obligations through a simulated business day.

Both should be able to inspect the same financial evidence.

## Mission

Make financial infrastructure accessible through open contracts, ready-to-use virtual institutions and reproducible experiments. Help developers answer three questions whenever money appears to move.

- What happened?
- What remains uncertain?
- What is safe to do next?

## Why developers need FinSim

A store submits a USD 50 payment. The merchant’s bank credits the account, but its reply never reaches the payment network. The customer sees a timeout. Should the store ship, retry or wait?

Change one detail. The network confirmed the payment, but the store missed the notification. The customer sees the same timeout.

In the first case, the network must resolve the original operation using participant evidence. In the second, the store can retrieve the confirmed result and complete the order. A second debit would be a mistake in either case.

The same uncertainty can arise when a school collects a fee, a subscription renews or an employer pays a salary. Developers need to choose where a failure occurs, inspect independent records and repeat the experiment after changing their code.

## Who FinSim serves

| User | What they should be able to do |
| --- | --- |
| Application developer | Integrate checkout, refunds or payouts without implementing a bank. |
| Financial service developer | Build a wallet, billing service or payment provider using reusable financial operations. |
| Institution or network engineer | Connect independent participants, configure capabilities and study routing, recovery and settlement. |
| Test or platform engineer | Turn a failure into a repeatable regression test that runs in isolation in CI. |
| Educator, student or researcher | Trace a financial rule from its requirement and design decision to its implementation, accounting effects and test evidence. |

## What works today

[Milestone 1 is complete and Milestone 2 is active](roadmap.md). Developers can run sample banks, connect custom participants, execute transfers, exercise card holds and ATM withdrawals, inject faults, inspect traces and resolve uncertain outcomes. FinSim also provides a double-entry ledger, virtual business time, snapshots and scenario replay within documented limits.

Try the [lost-reply walkthrough](quickstart.md#recovery-cases). Browser Demo, live sample banks and offline scenarios can have different opening balances. Resetting the platform does not rewind independent banks. See [known limitations](known-limitations.md).

Today a refund uses a new transfer referencing the captured transaction. The merchant checkout, dedicated refund tracking, application event inbox and unified project dashboard described below are proposed capabilities.

## Six product priorities

1. **Virtual financial infrastructure.** Supply working synthetic institutions, accounts and networks. Let developers configure or replace participants through documented contracts.
2. **Application financial services.** Make common operations accessible through a small API. A developer collecting an invoice should not have to coordinate individual bank operations.
3. **Financial correctness.** Preserve exact amounts, balanced journals, stable operation identities and traceable corrections. Keep uncertain outcomes explicit until evidence resolves them.
4. **Failure and recovery.** Let developers lose a reply, delay a notification or duplicate a request at a chosen point. Show which financial effects occurred and why.
5. **Repeatable automation.** Make fixtures, time, faults and expected outcomes controllable from tests. Distinguish observed results from modeled expectations and skipped checks.
6. **Education and research.** Publish examples that connect financial concepts with requirements, architecture decisions, implementation and verification. Make experiments reproducible by others.

## One platform at three levels

| Level | The developer controls | FinSim should supply |
| --- | --- | --- |
| Application | Orders, customer experience and fulfilment | Checkout, payment status, refunds and notifications |
| Financial service | Collection rules, reservations and distribution | Transfers, holds, recovery and accounting evidence |
| Infrastructure | Institutions, networks and participant behavior | Discovery, routing, fault injection, time controls and traces |

All three levels should share the same financial rules. A developer should be able to follow a checkout down to its transfer and journal evidence without maintaining a second financial model.

## The developer experience we want

### Integrate through a replaceable payment adapter

A store should be able to define the payment operations it needs, use a FinSim adapter during development and select a separately implemented provider adapter for production. The store should keep its order and fulfilment rules when the provider changes.

FinSim should publish reference interfaces, adapters and examples, starting with Spring Boot and a non-JVM client. The examples should show which behaviors can be shared and where provider-specific handling is necessary. Changing configuration can select an installed adapter. It cannot make two providers’ authorization, retry or refund semantics identical.

Documented HTTP interfaces should remain usable from any language without a mandatory SDK.

### Build a virtual financial ecosystem

Start with a funded customer, a merchant and sample banks. Replace one bank with a custom participant, add a wallet provider or biller, or construct a network from scratch.

An advanced experiment might connect several banks, merchants, gateways, ATMs and a settlement institution. A developer could run a simulated business day, interrupt a participant during a payment, advance the clock to a clearing cutoff and examine which obligations remain outstanding.

Developers should be able to save the environment definition, share synthetic fixtures and recreate the experiment independently. A reproducible experiment must account for participant state as well as platform state.

### Work from one developer dashboard

Evolve the Simulation Cockpit into a workspace where a developer can follow a project from setup to a repeatable test.

1. Create a project and choose a ready-made environment or configure one.
2. Provision institutions, merchants, customers, accounts and synthetic credentials.
3. Select payment methods, configure financial policies and try a checkout.
4. Generate an integration example and inspect transactions, events, balances and journals.
5. Inject failures, advance virtual time and examine recovery decisions.
6. Record a scenario, replay it and export fixtures for automated testing.

The same essential workflows should be available through documented APIs or the CLI. A CI job should be able to create a disposable environment, run assertions, retain a diagnostic trace and tear everything down without opening a browser.

## First proof of value

Build a small Spring Boot store against the existing platform APIs. Identify which financial responsibilities the store has to implement. Use that evidence to design the smallest useful merchant interface. Repeat the integration with a non-JVM client over HTTP.

Use one currency, no fees and no unrelated account activity. Run two independent cases against fresh fixtures.

| Case | Failure | Required outcome |
| --- | --- | --- |
| Lost bank reply | The bank processes a USD 50 payment but its reply is lost. | Preserve uncertainty and resolve the original attempt without collecting again. |
| Lost store notification | Payment succeeds, but the store misses the notification and later receives it twice. | Retrieve the confirmed outcome and fulfil the order once. |

For the lost-store-notification case, because merchant notification infrastructure is still proposed, start with a small store-side notification harness that drops the initial success notification, retrieves the confirmed payment outcome, and delivers the same logical success event twice as separate delivery attempts (preserving the same event identity across both). Assert after each delivery that fulfilment count remains exactly one and no additional collection occurs.

In each case, verify one successful collection and one fulfilment. Refund USD 15. Compare each account with its own opening balance against participant and ledger fixtures independently. The customer should be down USD 35 and the merchant up USD 35. Recreate the platform and participant fixtures and reproduce both cases in CI.

FinSim supplies financial evidence. The store proves fulfilment. The demonstration establishes payment and posting behavior. Institutional clearing and final settlement require separate evidence.

## Where the platform could grow

| Application | Reusable financial behavior | Remains with the application |
| --- | --- | --- |
| School, hospital or utility portal | Bill inquiry, partial collection and receipts | Eligibility, services and tariffs |
| Subscription service | Mandates, scheduled collection and retry rules | Plans, access and entitlements |
| Marketplace | Commission, conditional release and seller payouts | Service delivery and acceptance |
| Payroll system | Batch disbursement and recovery of individual items | Salary calculation and employment rules |
| Wallet or banking application | Funding, withdrawal, transfers and statements | Customer experience and product policies |
| Institutional simulation | Clearing, liquidity, settlement and synthetic currency conversion | Research questions and experiment design |

Prioritize new capabilities when a reference application exposes a reusable financial rule, a contributor can maintain it and a scenario can demonstrate its correctness. Apply the same test to specialized products such as lending, installment plans and insurance.

## Principles and boundaries

- Keep the core open source, free to run locally and self-hostable. Local development and CI come first. Shared hosting depends on isolation, demand and operating capacity.
- Preserve participant compatibility. Discover optional capabilities explicitly. Document contract changes and the limits of each simulation.
- Label simulated financial data `SYNTHETIC`. Use test identities and instruments only. FinSim will not hold real funds, accept real payment credentials or connect to live financial networks.
- Keep production provider adapters in the consuming application. A passing FinSim scenario cannot establish provider compatibility, regulatory compliance or scheme certification. Production integrations require separate testing.
- Keep private data out of the shared demo. Follow the [security policy](../SECURITY.md).

## How we will measure progress

| Question | Proposed evidence |
| --- | --- |
| Can a newcomer get started? | Observe at least three first-time users. Target a median of 15 minutes or less from installed prerequisites to a verified payment. Report image downloads separately. |
| Can a developer change adapters? | Run the same store tests against FinSim and an independent test adapter without changing order or fulfilment logic. Document behavior that needs provider-specific tests. |
| Does recovery prevent duplicates? | Require zero duplicate financial effects and zero duplicate fulfilments in the published failure suite. Report missing required evidence as incomplete verification. |
| Is integration language-independent? | A Spring Boot store and a non-JVM client complete the same scenarios through documented interfaces. |
| Can another developer reproduce an experiment? | Export a dashboard scenario and run it in a fresh CI environment. Compare outcomes, signed balance changes and causal ordering while allowing generated IDs and wall-clock timestamps to differ. |

These are proposed targets. No benchmark results are claimed.

## How the vision becomes a commitment

The [roadmap](roadmap.md) distinguishes committed work from longer-term possibilities. Discuss changes in a public issue labeled `roadmap` under [Governance](../GOVERNANCE.md). Follow the [ADR process](../CONTRIBUTING.md#when-you-need-an-adr) for changes to contracts, state machines, module boundaries or locked rules.

## Checkout and institutional settlement

The delivery sequence for this vision separates two kinds of evidence.

- **M3 — Application checkout.** Demonstrate a posted synthetic transfer, recovery, fulfilment, refunds, disputes, reconciliation and replay. The checkout example ends at customer and merchant postings. A completed payment makes no claim about interbank finality.
- **M6 — Institutional clearing and settlement.** Model obligations between institutions, clearing, settlement instructions, liquidity and finality. Demonstrate separately when an obligation becomes final and how subsequent adjustments are recorded.

M6 is the proposed place for this work in the expanded roadmap. The public roadmap process determines scheduling.

**Related reading** · [Glossary](glossary.md) · [Ledger architecture](architecture/ledger.md) · [Roadmap](roadmap.md)
