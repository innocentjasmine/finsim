# FinSim Roadmap

> **Everything on this page marked "planned" does not exist yet.** This roadmap is the public form of the original Technical Architecture Specification (TAS 1.0), reorganized into milestones and with known design problems corrected (see section 5). If this page and the README disagree about what works today, the README wins.

## 1. How to read this

Check the [API catalogue](api-catalogue.md) for implemented endpoints, [availability by interface](https://finsim.mhnuk2007.tech/roadmap/#availability) for Cockpit and CLI support, and [known limitations](known-limitations.md) before interpreting a run. An accepted ADR describes the agreed design. The corresponding implementation can still be open.

- **Committed** milestones (M1 to M3) are what the maintainers are building now, in order.
- **Horizon** items are planned but unscheduled. They are open for contributors; see `help wanted` and `roadmap` labels.
- **Backlog** items are ideas that need a design before anyone starts.
- Fidelity tags describe how closely a domain imitates reality:

| Tag | Meaning |
|---|---|
| Faithful | Implements the specified behavior and lifecycle within a documented model |
| Structural | Represents entities and state transitions; simplifies mechanics |
| Abstracted | Simplified interface only |
| Simulated | Synthetic data, configurable rules, or simulated external actors |
| Not modeled | Explicitly out of scope |

Changing a domain's fidelity tag requires a pull request that updates this page.

## 2. Committed milestones

### M1: Hello, transaction
Four independent sample banks (Java, Python, Node.js/TypeScript, Go) transact through the `finsim/v1` contract.
Transfer state machine with `UNKNOWN`, idempotency, reason codes, fault injection (delay, timeout, duplicate, stage-targeted & `RESPONSE_LOST_AFTER_PROCESSING`), Two-Clocks trace waterfall, `finsim verify`, Web Simulation Cockpit (`web/`), Public Website & Docs Hub (`site/`), Docker Compose quickstart.
Issue list: [milestone-1-issues.md](milestone-1-issues.md) (`0` open `milestone-1` issues — release-readiness follow-ups shipped in `#177`/[#262](https://github.com/mhnuk2007/finsim/pull/262)/[#279](https://github.com/mhnuk2007/finsim/pull/279), `#198`/[#276](https://github.com/mhnuk2007/finsim/pull/276), `#207`/[#282](https://github.com/mhnuk2007/finsim/pull/282), `#208`/[#277](https://github.com/mhnuk2007/finsim/pull/277), and `#214`/[#274](https://github.com/mhnuk2007/finsim/pull/274)); canonical API endpoint catalogue: [api-catalogue.md](api-catalogue.md) ([#174](https://github.com/mhnuk2007/finsim/issues/174)).
### M2: Cards, time, and money movement

[PR #331](https://github.com/mhnuk2007/finsim/pull/331) closed [#301](https://github.com/mhnuk2007/finsim/issues/301). Demo now checks the destination after a confirmed debit and preserves a rejected reversal for manual review. The [four timeout cases](quickstart.md#recovery-cases) compare the expected balances with the Java simulator and Spring Boot tests.

- **Active M2 quality, usability & scalability tracker ([`#300`](https://github.com/mhnuk2007/finsim/issues/300)):** Coordinates open Milestone 2 work across payment correctness (`#302`–`#304`, `#307`–`#308`, `#115`), website/onboarding/docs/CI (`#309`, `#312`, `#314`–`#318`, `#320`), recovery & measured performance (`#323`, `#326`–`#328`, `#281`), and ledger/history/extended UI (`#171`, `#172`, `#179`, `#201`, `#211`, `#213`). Issue `#300` maintains the current checklist; completed work and companion hardening include: all-4-bank Conformance CI ([#58](https://github.com/mhnuk2007/finsim/issues/58)/[#336](https://github.com/mhnuk2007/finsim/pull/336)), legacy `institutions` cleanup in `V13` ([#62](https://github.com/mhnuk2007/finsim/issues/62)/[#337](https://github.com/mhnuk2007/finsim/pull/337)), strict bank leg evidence validation ([#305](https://github.com/mhnuk2007/finsim/issues/305)/[#342](https://github.com/mhnuk2007/finsim/pull/342)), Demo duplicate-delivery tracing on rejected legs & reversals ([#340](https://github.com/mhnuk2007/finsim/issues/340)/[#399](https://github.com/mhnuk2007/finsim/pull/399)), ATM `QUERY_DISPENSE` duplicate-delivery tracing ([#357](https://github.com/mhnuk2007/finsim/issues/357)/[#398](https://github.com/mhnuk2007/finsim/pull/398)), unsafe PRNG seed rejection ([#381](https://github.com/mhnuk2007/finsim/issues/381)/[#401](https://github.com/mhnuk2007/finsim/pull/401)), ATM `confirmDispense` & dispense-status evidence guards ([#343](https://github.com/mhnuk2007/finsim/issues/343)/[#402](https://github.com/mhnuk2007/finsim/pull/402), [#338](https://github.com/mhnuk2007/finsim/issues/338)/[#403](https://github.com/mhnuk2007/finsim/pull/403)), hold protection ([#344](https://github.com/mhnuk2007/finsim/issues/344)/[#404](https://github.com/mhnuk2007/finsim/pull/404)), snapshot unresolved-transfer guard ([#345](https://github.com/mhnuk2007/finsim/issues/345)/[#405](https://github.com/mhnuk2007/finsim/pull/405)), `V14` journal & ATM commit invariants ([#346](https://github.com/mhnuk2007/finsim/issues/346)/[#406](https://github.com/mhnuk2007/finsim/pull/406)), stale `IN_PROGRESS` recovery ([#306](https://github.com/mhnuk2007/finsim/issues/306)/[#407](https://github.com/mhnuk2007/finsim/pull/407)), responsive header menu & Playwright checks ([#375](https://github.com/mhnuk2007/finsim/issues/375)/[#409](https://github.com/mhnuk2007/finsim/pull/409)), shared `PaymentLegEvidence` scenario validation ([#358](https://github.com/mhnuk2007/finsim/issues/358)/[#410](https://github.com/mhnuk2007/finsim/pull/410)), operation-aware ATM/transfer idempotency ([#356](https://github.com/mhnuk2007/finsim/issues/356)/[#411](https://github.com/mhnuk2007/finsim/pull/411)), Cockpit edge redirect & bundle-404 hardening ([#382](https://github.com/mhnuk2007/finsim/issues/382)/[#413](https://github.com/mhnuk2007/finsim/pull/413), [#383](https://github.com/mhnuk2007/finsim/issues/383)/[#414](https://github.com/mhnuk2007/finsim/pull/414)), WCAG 2.5.3 accessible names ([#374](https://github.com/mhnuk2007/finsim/issues/374)/[#415](https://github.com/mhnuk2007/finsim/pull/415)), CLI `EXIT_INCOMPLETE = 3` on skipped live balance assertions ([#349](https://github.com/mhnuk2007/finsim/issues/349)/[#416](https://github.com/mhnuk2007/finsim/pull/416); `#418` follow-up), Demo storage-denied fallback ([#368](https://github.com/mhnuk2007/finsim/issues/368)/[#417](https://github.com/mhnuk2007/finsim/pull/417)), local payment load benchmark ([#324](https://github.com/mhnuk2007/finsim/issues/324)/[#440](https://github.com/mhnuk2007/finsim/pull/440)), `V15` capture settlement ownership & connection release ([#325](https://github.com/mhnuk2007/finsim/issues/325)/[#441](https://github.com/mhnuk2007/finsim/pull/441)), Playwright Demo Mode smoke tests ([#419](https://github.com/mhnuk2007/finsim/issues/419)/[#442](https://github.com/mhnuk2007/finsim/pull/442)), topology leg arrow orientation ([#365](https://github.com/mhnuk2007/finsim/issues/365)/[#443](https://github.com/mhnuk2007/finsim/pull/443)), mobile header accessibility & zoom checks ([#421](https://github.com/mhnuk2007/finsim/issues/421)/[#444](https://github.com/mhnuk2007/finsim/pull/444)), Traces detail refresh & race protection ([#363](https://github.com/mhnuk2007/finsim/issues/363)/[#449](https://github.com/mhnuk2007/finsim/pull/449), [#453](https://github.com/mhnuk2007/finsim/issues/453)/[#454](https://github.com/mhnuk2007/finsim/pull/454)), pre-mutation transfer stage validation ([#359](https://github.com/mhnuk2007/finsim/issues/359)/[#462](https://github.com/mhnuk2007/finsim/pull/462)), `V16` durable pending activation through restore/reset ([#360](https://github.com/mhnuk2007/finsim/issues/360)/[#473](https://github.com/mhnuk2007/finsim/pull/473)), exact 48-bit Java PRNG cursor restoration after mixed integer and double draws in snapshot v2 ([#321](https://github.com/mhnuk2007/finsim/issues/321)/[#488](https://github.com/mhnuk2007/finsim/pull/488)), and deterministic precedence for overlapping fault rules across snapshot restores ([#322](https://github.com/mhnuk2007/finsim/issues/322)/[#492](https://github.com/mhnuk2007/finsim/pull/492)).
- **Card authorization model** (section 6): authorize, full or partial capture, void and expiry — platform-managed lifecycle shipped by @maestro-00 in [#204](https://github.com/mhnuk2007/finsim/issues/204) / [#296](https://github.com/mhnuk2007/finsim/pull/296) (`V11`, `HOLD_CAPTURE`, `VirtualClock` expiry, `#32` snapshot extension; see [authorizations.md](architecture/authorizations.md) and accepted [ADR 0004](adr/0004-card-authorization-lifecycle.md)/[#261](https://github.com/mhnuk2007/finsim/pull/261)); issuer-managed `CARD_AUTHORIZATION` follow-up and Cockpit visualizer — [#213](https://github.com/mhnuk2007/finsim/issues/213) (unblocked).
- **Virtual clock** for business time (authorization expiry, due dates) — core `finsim-sim` engine, Two Clocks `TraceEvent.virtualAt`, Scenario DSL `startTime`/`ADVANCE_TIME`, and [virtual-clock.md](architecture/virtual-clock.md) shipped in [#27](https://github.com/mhnuk2007/finsim/issues/27) / [#185](https://github.com/mhnuk2007/finsim/pull/185) (fixed in [#191](https://github.com/mhnuk2007/finsim/issues/191) / [#235](https://github.com/mhnuk2007/finsim/pull/235)); [ADR 0003](adr/0003-virtual-clock-api-and-control-guard.md) accepted in [#186](https://github.com/mhnuk2007/finsim/pull/186); HTTP endpoints (`GET /api/v1/clock`, `POST /api/v1/clock/advance`) & shared `prod` guard (`finsim.simulation.control-enabled`) shipped by @innocentjasmine in [#173](https://github.com/mhnuk2007/finsim/issues/173) / [#256](https://github.com/mhnuk2007/finsim/pull/256); Cockpit Virtual Clock header bar & controls (`VirtualClockWidget`, quick jumps `+15m`/`+1h`/`+24h`, custom `advanceBy`/`advanceTo`, Demo & Live modes, `Read-Only (Prod Guard)` awareness) shipped by @innocentjasmine in [#210](https://github.com/mhnuk2007/finsim/issues/210) / [#264](https://github.com/mhnuk2007/finsim/pull/264).
- **Simple ledger** with balanced double-entry journals and invariant tests — core ledger, Flyway `V9__double_entry_ledger.sql`, `simulation_run_id` scoping, hold reservations, and [ledger.md](architecture/ledger.md) shipped by @innocentjasmine in [#28](https://github.com/mhnuk2007/finsim/issues/28) / [#258](https://github.com/mhnuk2007/finsim/pull/258), unblocking read-only `/api/v1/ledger/*` endpoints in [#172](https://github.com/mhnuk2007/finsim/issues/172) (accepted [ADR 0006](adr/0006-ledger-read-api.md)/[#260](https://github.com/mhnuk2007/finsim/pull/260)) and Cockpit live balances & ledger view in [#211](https://github.com/mhnuk2007/finsim/issues/211).
- **Simulation state snapshot and reset engine** for CI and deterministic replay — shipped in [#32](https://github.com/mhnuk2007/finsim/issues/32) (`simulation_run_id` schema scoping in [#258](https://github.com/mhnuk2007/finsim/pull/258); accepted [ADR 0005](adr/0005-simulation-snapshot-reset-restore.md) in [#255](https://github.com/mhnuk2007/finsim/pull/255); PR 1 `finsim-sim` coordinator & participants in [#290](https://github.com/mhnuk2007/finsim/pull/290); PR 2 Flyway `V10`, `SimulationLifecycleService`, and active-run gating in [#291](https://github.com/mhnuk2007/finsim/pull/291); PR 3 `/api/v1/simulations/*` HTTP API & OpenAPI contract in [#293](https://github.com/mhnuk2007/finsim/pull/293); PR 4 50-scenario Testcontainers leakage suite, `100/500/1,000`-account p50/p95 benchmark, and [simulation-lifecycle.md](architecture/simulation-lifecycle.md) in [#294](https://github.com/mhnuk2007/finsim/pull/294)), Cockpit header snapshot/reset controls — [#210](https://github.com/mhnuk2007/finsim/issues/210) (clock controls shipped in [#264](https://github.com/mhnuk2007/finsim/pull/264); snapshot/reset unblocked by `#32`), plus interactive Web Cockpit Scenario Runner & Replay Diff inspector — [#201](https://github.com/mhnuk2007/finsim/issues/201).
- **Transfer history & optional account inquiry APIs**: paginated `GET /api/v1/transfers`, `networkId`/`createdAt`/`updatedAt` metadata, `V12` history indexes, and Cockpit paginated Traces history shipped by @maestro-00 in [#170](https://github.com/mhnuk2007/finsim/issues/170) / [#334](https://github.com/mhnuk2007/finsim/pull/334) (accepted [ADR 0008](adr/0008-paginated-transfer-history-api.md)/[#278](https://github.com/mhnuk2007/finsim/pull/278); paginated `finsim transfers` CLI listing shipped in [#420](https://github.com/mhnuk2007/finsim/issues/420) / [#482](https://github.com/mhnuk2007/finsim/pull/482)); optional capability-gated `ACCOUNT_INQUIRY` balance endpoint — [#171](https://github.com/mhnuk2007/finsim/issues/171).
- **Security & CLI follow-ups from `#177`:** `--admin-token` / `FINSIM_ADMIN_TOKEN` in `finsim-cli` shipped in [#280](https://github.com/mhnuk2007/finsim/issues/280) / [#388](https://github.com/mhnuk2007/finsim/pull/388); hosted-demo transfer rate limits and DB retention in `prod` — [#281](https://github.com/mhnuk2007/finsim/issues/281).
- **Registry management extensions**: custom network creation (`POST /api/v1/networks` & `finsim networks create`) shipped in [#205](https://github.com/mhnuk2007/finsim/issues/205) / [#252](https://github.com/mhnuk2007/finsim/pull/252); institution status updates (`PATCH /api/v1/institutions/{id}`), member removal (`DELETE /api/v1/networks/{networkId}/members/{institutionId}`), CLI commands, and `finsim.platform.admin-enabled` guard shipped by @maestro-00 in [#194](https://github.com/mhnuk2007/finsim/issues/194) / [#271](https://github.com/mhnuk2007/finsim/pull/271) ([ADR 0007](adr/0007-registry-lifecycle-api.md)); Cockpit `NetworkView` controls — [#212](https://github.com/mhnuk2007/finsim/issues/212) (unblocked).
- **Sample ATM institution & partial-dispense reconciliation (#33)** — shipped in [#251](https://github.com/mhnuk2007/finsim/pull/251) ([ADR 0002](adr/0002-atm-participant-and-partial-dispense.md) accepted in [#178](https://github.com/mhnuk2007/finsim/pull/178), adding `samples/atm-java` / `atm-01`, `/finsim/v1/atm/*`, cassette simulation, and `/api/v1/.../atm/withdrawals`), paired with interactive Cockpit ATM simulation open in [#179](https://github.com/mhnuk2007/finsim/issues/179); sample **merchant** and **gateway** institutions remain planned.
- Fault types extended: hardware dispense failures (shipped for ATM in [#251](https://github.com/mhnuk2007/finsim/pull/251)), failed capture, and delayed webhook (planned).

### M3: Disputes, reconciliation, replay
- **Disputes and chargebacks** as a sibling aggregate that never mutates the original payment. Scheme-specific reason codes, deadlines on the virtual clock, representment, arbitration. Scheme rules are synthetic.
- **Reconciliation:** statement upload, matching against FinSim's records only, break classification.
- **Scenario recording and replay:** a recorded scenario reproduces the same financial effects, including injected faults.
- **Demo target:** checkout, settlement, chargeback, reconciliation, all in one trace.

## 3. Horizon (planned, unscheduled)

| Area | Content | Fidelity target |
|---|---|---|
| Clearing and settlement | Bilateral and multilateral netting, settlement instructions, finality events, RTGS queues, liquidity positions and reservations, gridlock resolution, credit exposure ledgers | Faithful |
| Interoperability | ISO 20022 adapter with pinned schemas (pacs.008, pacs.002, camt.056, camt.029, pacs.004, camt.053, acmt.023, acmt.024), MT940, webhooks with signing and replay protection, SDKs | Faithful (base schemas) |
| Compliance and FX | Screening as a configurable policy gate with synthetic lists and maker-checker; FX conversion with two legs and Herstatt-risk recording; intraday credit | Faithful lifecycle, Simulated data |
| Platform hardening | Multi-tenancy, RBAC, row-level security, hosted institution containers with isolation and scanning, message-level signing (JWS) | Faithful |
| Regulatory | Simulated regulatory reports with ACK/NACK lifecycle | Structural, Simulated |

## 4. Backlog (needs design first)

These appeared in early drafts of the README but have no architecture or requirements yet. Each needs a short design proposal (ADR) before work starts.

- **Commerce:** payment intents, subscriptions and dunning, split payments and marketplace payouts.
- **Bill payments:** billers, presentment, validation, partial payments, aggregation.
- **Fees:** declarative fee schedules, computation at trigger points, fee ledgers, disclosure, reversal on refund, tax on fees.
- **Scenario DSL and CI packaging:** a declarative, versionable scenario format (`finsim/scenario/v1` DSL & isolated replay shipped in [#26](https://github.com/mhnuk2007/finsim/issues/26) / [#167](https://github.com/mhnuk2007/finsim/pull/167); reusable GitHub Action packaging planned).
- **Branching of simulation environments** (snapshot, restore, and baseline reset shipped in [`#32`](https://github.com/mhnuk2007/finsim/issues/32); see [simulation-lifecycle.md](architecture/simulation-lifecycle.md)).
- **Compatibility modes:** Stripe- or Plaid-shaped endpoints (needs trademark and terms review).
- **Rails:** ACH/Nacha, SEPA, and card-network message formats.
- Auto-collateralization, cross-currency netting, PvP and DvP settlement, general KYC, real data feeds. These are deliberately deferred and may never be built.

## 5. Corrections to TAS 1.0 (decisions folded into this roadmap)

The original specification contained the following problems. These are the decisions going forward; each will get an ADR when the relevant code is written.

1. **Gridlock cycle feasibility.** A cycle may only be executed atomically if every participant stays non-negative: for each participant *i* in the cycle, `L[i] + incoming(i) − outgoing(i) ≥ 0`. The earlier aggregate test (total deficit at most total incoming) is insufficient.
2. **Intraday credit and the liquidity invariant.** The invariant `available + reserved = total` is unchanged. Credit headroom is tracked in its own ledger, and the amount a participant may actually spend is *effective available = available + unused credit headroom*. Credit never changes `total`.
3. **`FAILED` is not a transfer state.** Transfer states are CREATED, ACCEPTED, IN_PROGRESS, COMPLETED, REJECTED, UNKNOWN. A definitive failure is REJECTED with a reason code. UNKNOWN resolves only to COMPLETED or REJECTED. (`FAILED` remains valid for settlement instructions and clearing cycles.)
4. **Cancellation window.** Cancellation is allowed only before settlement begins (CREATED, QUEUED). Once an instruction is SETTLING or later, undoing it is a new `Adjustment`, never a cancellation.
5. **Two clocks.** Security checks (signature timestamp window, nonce TTL, key validity) use the **wall clock**. Business logic (deadlines, expiry, cut-offs, due dates) uses the **virtual clock**. Replay records both, so the same scenario yields the same outcome.
6. **Data ownership.** `settlement_instructions` belongs to the settlement module only; clearing references it by id. Append-only tables (finality events, audit records) do not carry `updated_at` or an optimistic-lock `version`, because they are never updated.
7. **Reason codes.** The reason-code list must be verified against the current ISO 20022 external code sets before it is frozen. Known items to check: the code for a missed cut-off (believed to be `TM01`, not `FF05`), and `AM04` being used for both insufficient funds and credit limit exceeded. Where no clean ISO code exists, FinSim defines its own code and marks it as FinSim-specific.
8. **Simulation timing.** Determinism is a design rule from day one (seeded randomness, no hidden wall-clock dependence, recorded external calls). The *replay engine* ships in M3. Earlier phase tables that placed simulation in different phases are superseded by this page.
9. **Phase table.** This roadmap replaces the phase tables in the original README, requirements, and TAS. Stub-first still applies: where a later domain needs an early hook (for example ISO 20022), a stub ships first.

## 6. Card authorization model (M2)

FinSim supports platform-managed card holds under [ADR 0004](adr/0004-card-authorization-lifecycle.md). See [Card authorization architecture](architecture/authorizations.md) for settlement, expiry, and recovery.

| Action | Effect on the hold |
| --- | --- |
| Authorize | Reserve funds and reduce available balance. Settled balance stays unchanged. |
| Capture | Settle all or part of the hold through a transfer. Omitting `amount` captures the remaining hold. A successful `finalCapture: true` releases any remainder. |
| Void or expire | Release the uncaptured amount. Earlier settlements remain intact. Expiry uses virtual time. |
| Resolve an uncertain capture | Keep the funds reserved while the capture is `UNKNOWN`. Resolve the linked transfer before attempting another capture or void. |

A **refund** is a new transfer with its own idempotency key. Use the captured transaction ID as its reference. There is no separate authorization refund endpoint. Disputes are planned for M3.

## 7. Locked rules

These cannot change without an ADR. They protect the properties that make FinSim trustworthy.

| Rule | How it is enforced |
|---|---|
| FinSim never mutates an external institution's data | Adapter-only communication; no shared database |
| Institutions declare capabilities; the platform routes only to what they declare | Capability check at every routed call |
| Every financial mutation is idempotent | Idempotency keys, tested by property-based tests |
| `UNKNOWN` outcomes are resolved before any retry | Orchestrator blocks retry while UNKNOWN |
| Every posted journal balances | Database constraint and service check |
| Finality is monotonic and append-only | No update or delete; reversal is a new Adjustment |
| Conservation invariants hold (netting sums to zero, `available + reserved = total`) | Runtime check aborts on violation |
| A dispute never mutates the original payment | Invariant test |
| Everything simulated is labeled `SYNTHETIC` | Schema-level check |
| Decision algorithms are deterministic under a scenario seed | Replay tests |
| Fidelity changes are explicit | PR updates this page |
| No uploaded code runs inside the FinSim API process | Hosted code runs only in isolated containers |

## 8. Honest boundaries

FinSim is a synthetic testing environment. It will not hold real funds, connect to real payment networks, sanctions lists, FX feeds, or regulators, or claim conformance to any real scheme's rules. Passing FinSim tests does not replace certification with a real network.
