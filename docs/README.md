# FinSim Documentation Index

Central guide to FinSim documentation organized by **status** and **audience**.

> **Status key:**
> - **Implemented** — Describes behavior running on `main` today.
> - **Accepted ADR** — Agreed architectural decision (implementation may still be tracked separately).
> - **Proposed / Consultation** — Under community review; **not** yet committed roadmap scope. See [roadmap consultation #450](https://github.com/mhnuk2007/finsim/issues/450) (open through **2027-01-04**).
> - **Research** — Exploratory analysis and benchmarks informing design choices.

If this index and a milestone page disagree about what runs today, check [api-catalogue.md](api-catalogue.md) and [known-limitations.md](known-limitations.md).

---

## 1. Start Here (Implemented)

| Document | Audience | Purpose |
|---|---|---|
| [quickstart.md](quickstart.md) | Developers, evaluators | Zero-backend Demo Mode, offline CLI replay, and local Docker Compose recovery exercises |
| [known-limitations.md](known-limitations.md) | Developers, reviewers | Reliable experiment guidance, participant reconciliation, current caveats, and local measurement links |
| [academic-lab-guide.md](academic-lab-guide.md) | Educators, students | Course labs covering `UNKNOWN` reconciliation, idempotency, faults, and conformance |
| [roadmap.md](roadmap.md) | All contributors | Current committed milestones (M1–M3), fidelity tags, and Horizon items |
| [deployment-oracle-cloud.md](deployment-oracle-cloud.md) | Operators | Deploying FinSim to Oracle Cloud Infrastructure (Always Free Tier) |

## 2. Contracts, APIs & Schema (Implemented)

| Document | Purpose |
|---|---|
| [contract-v1.md](contract-v1.md) | Mandatory `finsim/v1` participant HTTP contract and error semantics |
| [api-catalogue.md](api-catalogue.md) | Canonical catalogue of implemented platform and participant endpoints |
| [database.md](database.md) | PostgreSQL 17 schema, Flyway migration inventory, constraints, and Testcontainers notes |
| [registry.md](registry.md) | Institutions, networks, memberships, and lifecycle rules |

## 3. Architecture & Local Benchmarks (Implemented)

| Document | Purpose |
|---|---|
| [architecture/ledger.md](architecture/ledger.md) | Run-scoped double-entry ledger, append-only postings, and balance invariants |
| [architecture/authorizations.md](architecture/authorizations.md) | Platform-managed card authorization, hold, capture, void, and expiry lifecycle |
| [architecture/virtual-clock.md](architecture/virtual-clock.md) | Virtual clock and deterministic Two-Clocks time-travel engine |
| [architecture/simulation-lifecycle.md](architecture/simulation-lifecycle.md) | Snapshot, restore, reset, durable pending activation, and lifecycle benchmark |
| [architecture/lifecycle-load.md](architecture/lifecycle-load.md) | Matched single-entry and batched opening journal benchmarks for reset and restore |
| [architecture/capture-pool.md](architecture/capture-pool.md) | Authorization capture connection occupancy study and settlement ownership (`V15`) |
| [architecture/payment-load.md](architecture/payment-load.md) | Opt-in local loopback payment load test (in-process participant doubles) |
| [architecture/fault-load.md](architecture/fault-load.md) | Fault-rule query, contention and retry profile |

## 4. Contributors, Governance & History

| Document | Status | Purpose |
|---|---|---|
| [good-first-issues.md](good-first-issues.md) | Active | Onboarding guide to starter and `help wanted` issues |
| [maintainer-program.md](maintainer-program.md) | Under consultation ([`#427`](https://github.com/mhnuk2007/finsim/issues/427), through **2027-01-03**) | Volunteer maintainer roles, eligibility, and 60-day associate trial |
| [milestone-1-issues.md](milestone-1-issues.md) | Historical | Completed Milestone 1 issue list |

---

## 5. Architecture Decision Records (Accepted)

| ADR | Title |
|---|---|
| [adr/0000-template.md](adr/0000-template.md) | ADR template |
| [adr/0001-resolving-unknown-transfers.md](adr/0001-resolving-unknown-transfers.md) | Resolving `UNKNOWN` transfers (lost credit leg) |
| [adr/0002-atm-participant-and-partial-dispense.md](adr/0002-atm-participant-and-partial-dispense.md) | ATM participant contract and partial-dispense reconciliation |
| [adr/0003-virtual-clock-api-and-control-guard.md](adr/0003-virtual-clock-api-and-control-guard.md) | Virtual Clock HTTP API and shared simulation control guard |
| [adr/0004-card-authorization-lifecycle.md](adr/0004-card-authorization-lifecycle.md) | Card authorization lifecycle (`authorize`, `capture`, `void`, `expiry`) |
| [adr/0005-simulation-snapshot-reset-restore.md](adr/0005-simulation-snapshot-reset-restore.md) | Simulation snapshot, reset, and restore engine |
| [adr/0006-ledger-read-api.md](adr/0006-ledger-read-api.md) | Read-only double-entry ledger HTTP API (`/api/v1/ledger/*`) |
| [adr/0007-registry-lifecycle-api.md](adr/0007-registry-lifecycle-api.md) | Registry lifecycle API |
| [adr/0008-paginated-transfer-history-api.md](adr/0008-paginated-transfer-history-api.md) | Paginated transfer history API |
| [adr/0009-optional-account-inquiry-capability.md](adr/0009-optional-account-inquiry-capability.md) | Optional account inquiry capability |

Open ADR proposals awaiting their 7-day comment period (not yet on `main`):
- [ADR 0010 (#459)](https://github.com/mhnuk2007/finsim/pull/459) — durable financial operation identity and recovery
- [ADR 0011 (#460)](https://github.com/mhnuk2007/finsim/pull/460) — merchant payment intent and attempt lifecycle
- [ADR 0012 (#461)](https://github.com/mhnuk2007/finsim/pull/461) — commerce module boundaries, transaction management and repair
- [ADR 0013 (#464)](https://github.com/mhnuk2007/finsim/pull/464) — transactional outbox, event delivery and merchant inbox
- [ADR 0014 (#467)](https://github.com/mhnuk2007/finsim/pull/467) — simulation lifecycle and commerce isolation
- [ADR 0015 (#470)](https://github.com/mhnuk2007/finsim/pull/470) — refund and return capacity
- [ADR 0016 (#471)](https://github.com/mhnuk2007/finsim/pull/471) — statements and reconciliation
- [ADR 0017 (#472)](https://github.com/mhnuk2007/finsim/pull/472) — disputes, chargebacks and adjustments
- [ADR 0018 (#489)](https://github.com/mhnuk2007/finsim/pull/489) — recorded scenario replay, determinism and compatibility
- [ADR 0019 (#490)](https://github.com/mhnuk2007/finsim/pull/490) — sandbox identity, access control and trust boundaries
- [ADR 0020 (#532)](https://github.com/mhnuk2007/finsim/pull/532) — optional issuer-managed card authorizations

---

## 6. Foundation & M3 Sandbox Docs (Proposed / Under Consultation)

> These documents define the proposed universal financial sandbox architecture and verification plan. Product positioning and roadmap adoption remain gated on [consultation #450](https://github.com/mhnuk2007/finsim/issues/450) (through **2027-01-04**).

| Document | Category | Purpose |
|---|---|---|
| [product-vision.md](product-vision.md) | Product | Proposed vision and first checkout experiment |
| [glossary.md](glossary.md) | Domain | Shared financial and recovery terminology |
| [financial-domain-model.md](financial-domain-model.md) | Domain | Relationships, holds, duplicate deliveries, and recovery invariants |
| [architecture/application-sandbox.md](architecture/application-sandbox.md) | Architecture | Proposed application sandbox architecture and recovery tests |
| [requirements/m3-application-sandbox.md](requirements/m3-application-sandbox.md) | Requirements | M3 Software Requirements Specification (SRS) |
| [design/m3-application-sandbox.md](design/m3-application-sandbox.md) | Design | M3 Software Design Document (SDD) |
| [architecture/transition-plan.md](architecture/transition-plan.md) | Migration | Staged migration, rollback, and acceptance gates |
| [testing/financial-correctness-matrix.md](testing/financial-correctness-matrix.md) | Correctness | Financial correctness regression matrix |
| [testing/m3-test-strategy.md](testing/m3-test-strategy.md) | Testing | M3 test strategy and evidence gates |
| [testing/financial-evidence-report.md](testing/financial-evidence-report.md) | Verification | Financial evidence report v1, schema, and illustrative Scenario F examples |
| [requirements/m3-traceability.md](requirements/m3-traceability.md) | Traceability | Mapping from M3 requirements to design, tests, and release evidence |

## 7. Research

| Document | Status | Purpose |
|---|---|---|
| [research/competitive-architecture-review-2026-12.md](research/competitive-architecture-review-2026-12.md) | Research | Competitive architecture review and financial verification opportunities (December 2026) |
