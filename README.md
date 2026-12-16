# FinSim

**An open-source simulator for financial networks: connect independent services, run realistic payment flows, and break them on purpose.**

[![License](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)
[![Status](https://img.shields.io/badge/status-pre--alpha-orange)](docs/roadmap.md)

**Live Website & Docs:** [finsim.mhnuk2007.tech](https://finsim.mhnuk2007.tech/) · **Interactive Cockpit (Demo Mode):** [finsim.mhnuk2007.tech/cockpit/](https://finsim.mhnuk2007.tech/cockpit/)

> **Status: pre-alpha.** FinSim is in its design phase. The architecture is documented; the code is being built milestone by milestone. This README only claims what exists. Everything else lives in the [roadmap](docs/roadmap.md).

## What is FinSim?

Most payment sandboxes simulate one provider. FinSim simulates the *network*: independently built services (a bank, a merchant, a gateway) talk to each other through one versioned contract, and FinSim orchestrates the payment, injects failures, and shows you the full trace.

You write the institution, in any language. FinSim connects it, tests it, and shows what happened.

**Everything in FinSim is synthetic.** It never holds real money, never talks to real payment networks, and labels every simulated entity `SYNTHETIC`.

## Why?

Timeouts, duplicate requests, and uncertain outcomes are the hardest parts of payment engineering, and the parts most sandboxes hide. FinSim makes them reproducible:

- **`UNKNOWN` is a real outcome.** A timeout never turns into "failed". Retries are blocked until the outcome is resolved.
- **Idempotency is enforced.** Duplicate requests never create a second financial effect.
- **Fault injection.** Delays, timeouts, and duplicate deliveries on demand.
- **Full trace.** Every stage, call, and fault in one view.

## Status

| Capability | Status |
|---|---|
| Design: architecture spec, requirements, contract sketch | Done (see `docs/`) |
| Build scaffold: Gradle modules, CI, module-boundary checks, CLI skeleton | Done |
| Database baseline: PostgreSQL + Flyway migrations, Testcontainers | Done |
| Transfer domain: aggregate root, state machine, append-only history | Done |
| Institution registry: registration, custom network creation, status updates (`ACTIVE`/`SUSPENDED`), member removal, `finsim.platform.admin-enabled` guard (`403 ADMIN_DISABLED`), and sandbox seed data | Done (`POST /api/v1/networks`, `PATCH /api/v1/institutions/{id}`, `DELETE /api/v1/networks/{networkId}/members/{institutionId}`, CLI commands, [ADR 0007](docs/adr/0007-registry-lifecycle-api.md), [#205](https://github.com/mhnuk2007/finsim/issues/205)/[#252](https://github.com/mhnuk2007/finsim/pull/252), [#194](https://github.com/mhnuk2007/finsim/issues/194)/[#271](https://github.com/mhnuk2007/finsim/pull/271)) |
| Sample bank (Java): in-memory bank implementing participant contract | Done (`samples/bank-java`, validated & 404/405 JSON errors in [#184](https://github.com/mhnuk2007/finsim/pull/184), strict JSON validation in [#237](https://github.com/mhnuk2007/finsim/pull/237)) |
| Sample bank (Python): in-memory bank implementing participant contract | Done (`samples/bank-python`, validation & 415/`exclude_none` parity in [#237](https://github.com/mhnuk2007/finsim/pull/237)) |
| Sample bank (Node.js/TypeScript): in-memory bank implementing participant contract | Done (`samples/bank-node`, Windows startup in [#228](https://github.com/mhnuk2007/finsim/pull/228), 405/415 & blank-field parity in [#237](https://github.com/mhnuk2007/finsim/pull/237)) |
| Sample bank (Go): in-memory bank using stdlib `net/http` | Done (`samples/bank-go`, [#141](https://github.com/mhnuk2007/finsim/pull/141), HTTP server timeouts in [#237](https://github.com/mhnuk2007/finsim/pull/237)) |
| Sample ATM (`atm-01`, Java): in-memory ATM terminal implementing `/finsim/v1/atm/*`, cassette inventory, deterministic fault simulation, and partial-dispense reconciliation (`ADR 0002`) | Done (`samples/atm-java`, `POST /api/v1/networks/{networkId}/atm/withdrawals`, `POST /api/v1/atm/withdrawals/{id}/confirmations`, `V8`, [#33](https://github.com/mhnuk2007/finsim/issues/33)/[#251](https://github.com/mhnuk2007/finsim/pull/251)) |
| Payment orchestration & ADR 0001 resolution: debit/credit orchestration, `UNKNOWN` state handling, resolve endpoint | Done (hardened in [#157](https://github.com/mhnuk2007/finsim/pull/157), [#181](https://github.com/mhnuk2007/finsim/pull/181), [#183](https://github.com/mhnuk2007/finsim/pull/183)) |
| Fault injection & Chaos invariants: `DELAY`, `TIMEOUT`, `DUPLICATE_DELIVERY` rules (with persisted stage targeting, `RESPONSE_LOST_AFTER_PROCESSING`, and `--stage`/`--behavior` CLI/API flags), jqwik property-based conservation tests | Done (hardened in [#157](https://github.com/mhnuk2007/finsim/pull/157), [#166](https://github.com/mhnuk2007/finsim/pull/166), [#167](https://github.com/mhnuk2007/finsim/pull/167), [#189](https://github.com/mhnuk2007/finsim/issues/189)/[#239](https://github.com/mhnuk2007/finsim/pull/239)) |
| Declarative Scenario DSL & deterministic replay: `finsim/scenario/v1` YAML/JSON fixtures, isolated & `--live` execution, canonical trace normalization, `ADVANCE_TIME` virtual clock stepping, `finsim scenario run --verify-replay` | Done (`docs/scenarios/lost-credit-timeout-and-recovery.yaml`, [#26](https://github.com/mhnuk2007/finsim/issues/26), [#167](https://github.com/mhnuk2007/finsim/pull/167), [#185](https://github.com/mhnuk2007/finsim/pull/185), [#235](https://github.com/mhnuk2007/finsim/pull/235), [#236](https://github.com/mhnuk2007/finsim/pull/236), [#239](https://github.com/mhnuk2007/finsim/pull/239)) |
| Virtual clock, time-travel engine, & HTTP API (M2): `DiscreteVirtualClock` (`finsim-sim`), Two Clocks (`TraceEvent.virtualAt`), `startTime` + `ADVANCE_TIME` scenario steps, `GET /api/v1/clock`, `POST /api/v1/clock/advance`, `SimulationControlGuard` (`403 SIMULATION_CONTROL_DISABLED`), & Cockpit `VirtualClockWidget` header controls | Done ([`docs/architecture/virtual-clock.md`](docs/architecture/virtual-clock.md), [#27](https://github.com/mhnuk2007/finsim/issues/27), [#185](https://github.com/mhnuk2007/finsim/pull/185), [#235](https://github.com/mhnuk2007/finsim/pull/235), [ADR 0003](docs/adr/0003-virtual-clock-api-and-control-guard.md) / [#186](https://github.com/mhnuk2007/finsim/pull/186), [#173](https://github.com/mhnuk2007/finsim/issues/173) / [#256](https://github.com/mhnuk2007/finsim/pull/256), [#210](https://github.com/mhnuk2007/finsim/issues/210) / [#264](https://github.com/mhnuk2007/finsim/pull/264)) |
| Double-entry ledger core & simulation snapshot/reset engine (M2): append-only `journal_entries` / `journal_postings` (`V9`), per-currency zero-sum invariants & PostgreSQL immutability rules, `NUMERIC(22, 8)` precision, `FIXTURE_EQUITY` opening balances, hold reservations, `simulation_run_id` scoping (`SimulationRunContext`), `SimulationCoordinator` (`#290`), Flyway `V10` `SimulationLifecycleService` (`#291`), `/api/v1/simulations/*` HTTP API & OpenAPI (`#293`), and 50-scenario suite & benchmark | Done ([`docs/architecture/ledger.md`](docs/architecture/ledger.md), [`docs/architecture/simulation-lifecycle.md`](docs/architecture/simulation-lifecycle.md), [#28](https://github.com/mhnuk2007/finsim/issues/28)/[#258](https://github.com/mhnuk2007/finsim/pull/258), [#32](https://github.com/mhnuk2007/finsim/issues/32) PRs 1–4/[#290](https://github.com/mhnuk2007/finsim/pull/290)/[#291](https://github.com/mhnuk2007/finsim/pull/291)/[#293](https://github.com/mhnuk2007/finsim/pull/293); remaining M2 `/api/v1/ledger/*` [#172](https://github.com/mhnuk2007/finsim/issues/172) & card auth [#204](https://github.com/mhnuk2007/finsim/issues/204)) |
| Participant conformance test engine: `finsim verify --url` 8-phase validation suite | Done |
| Transfer trace recording: stages, state changes, participant calls, injected faults, optional `virtualAt` & `TIME_ADVANCED` persistence (`V7`), `finsim trace` | Done ([#110](https://github.com/mhnuk2007/finsim/pull/110), [#241](https://github.com/mhnuk2007/finsim/pull/241)) |
| Multi-container Docker Compose quickstart: PostgreSQL 17, FinSim API, Bank A, Bank B, `atm-01`, healthchecks, and optional `bank-python`/`bank-go`/`bank-node`/`web` profiles | Done (`docker-compose.yml`, [#202](https://github.com/mhnuk2007/finsim/issues/202)/[#247](https://github.com/mhnuk2007/finsim/pull/247), [#251](https://github.com/mhnuk2007/finsim/pull/251)) |
| Dynamic network directory discovery: `GET /api/v1/networks/{id}/directory`, CLI `finsim directory` | Done |
| CLI transfer, resolve, fault, & scenario management: `finsim transfer`, `finsim resolve`, `finsim fault add/list/remove/clear` (`--stage`, `--behavior`), `finsim scenario run` | Done ([#189](https://github.com/mhnuk2007/finsim/issues/189)/[#239](https://github.com/mhnuk2007/finsim/pull/239), [#193](https://github.com/mhnuk2007/finsim/issues/193)/[#266](https://github.com/mhnuk2007/finsim/pull/266)) |
| CLI participant base URL subpaths, context path preservation, & path-segment encoding | Done ([#132](https://github.com/mhnuk2007/finsim/pull/132), [#133](https://github.com/mhnuk2007/finsim/pull/133), [#153](https://github.com/mhnuk2007/finsim/issues/153), [#229](https://github.com/mhnuk2007/finsim/pull/229)) |
| Cloud deployment & security hardening: production Docker Compose stack, Caddy automated TLS (`ACME_EMAIL`) + single-domain `/` + `/cockpit/` & Swagger/OpenAPI routing, forwarded headers, CORS for web frontends, `prod` mutation guards (`FINSIM_SIMULATION_CONTROL_ENABLED`, `FINSIM_PLATFORM_ADMIN_ENABLED`, `FINSIM_PLATFORM_FAULT_INJECTION_ENABLED`, optional `FINSIM_ADMIN_TOKEN`), and SSRF/metadata guards (`internal-hosts`, ULA/CGNAT) | Done (`docker-compose.prod.yml`, `docs/deployment-oracle-cloud.md`, [#157](https://github.com/mhnuk2007/finsim/pull/157), [#162](https://github.com/mhnuk2007/finsim/pull/162), [#163](https://github.com/mhnuk2007/finsim/pull/163), [#177](https://github.com/mhnuk2007/finsim/issues/177)/[#262](https://github.com/mhnuk2007/finsim/pull/262)/[#279](https://github.com/mhnuk2007/finsim/pull/279), [#180](https://github.com/mhnuk2007/finsim/pull/180), [#231](https://github.com/mhnuk2007/finsim/pull/231), [#256](https://github.com/mhnuk2007/finsim/pull/256), [#271](https://github.com/mhnuk2007/finsim/pull/271), [#273](https://github.com/mhnuk2007/finsim/pull/273)) |
| Web Simulation Cockpit: Vite + React 19 topology (with self-transfer `DEBIT`/`CREDIT` pills & labels), transfer runner (with `Test 409 Conflict` & `Copy CLI`), ADR 0001 resolution (with traversed `UNKNOWN` stepper & `Lost Ack After Processing ($50)` preset), Virtual Clock header bar (`VirtualClockWidget`, quick jumps `+15m`/`+1h`/`+24h`, custom `advanceBy`/`advanceTo`, & `Read-Only (Prod Guard)` awareness), optional session Operator Token (`Authorization: Bearer`), Two-Clocks (`virtualAt`, `TIME_ADVANCED`) trace waterfall, stage-targeted & `RESPONSE_LOST_AFTER_PROCESSING` fault rules (with PRNG `seed` & atomic `DELETE /api/v1/faults` clear), network management, two-way URL deep-linking (`?tab=&mode=&network=&tx=`), string-formatted `NUMERIC(22, 8)` money display, `localStorage` Live history, Demo & Live API modes, unified Flight-Deck theme & shared `finsim-theme` persistence, semantic `<h1>` + WCAG AA contrast & `noindex` query guard, self-hosted `@fontsource` fonts, RTL component suite, Caddy container (`/cockpit/` subpath in prod with immutable `/assets/*` caching), and CI workflow | Done (`web/`, [#135](https://github.com/mhnuk2007/finsim/pull/135), [#158](https://github.com/mhnuk2007/finsim/pull/158), [#162](https://github.com/mhnuk2007/finsim/pull/162), [#164](https://github.com/mhnuk2007/finsim/pull/164), [#231](https://github.com/mhnuk2007/finsim/pull/231), [#232](https://github.com/mhnuk2007/finsim/pull/232), [#234](https://github.com/mhnuk2007/finsim/pull/234), [#241](https://github.com/mhnuk2007/finsim/pull/241), [#245](https://github.com/mhnuk2007/finsim/pull/245), [#264](https://github.com/mhnuk2007/finsim/pull/264), [#266](https://github.com/mhnuk2007/finsim/pull/266), [#214](https://github.com/mhnuk2007/finsim/issues/214)/[#274](https://github.com/mhnuk2007/finsim/pull/274), [#198](https://github.com/mhnuk2007/finsim/issues/198)/[#276](https://github.com/mhnuk2007/finsim/pull/276), [#208](https://github.com/mhnuk2007/finsim/issues/208)/[#277](https://github.com/mhnuk2007/finsim/pull/277), [#207](https://github.com/mhnuk2007/finsim/issues/207)/[#282](https://github.com/mhnuk2007/finsim/pull/282), [#285](https://github.com/mhnuk2007/finsim/pull/285), [#286](https://github.com/mhnuk2007/finsim/pull/286)) |
| Public Website & Docs Hub: standalone Next.js 15 App Router site and technical docs hub (`13` routes / `20` static pages, per-page OG/Twitter metadata, `og-image.png`, favicons, JSON-LD structured data, 1:1 Home FAQ & comparison block, `/llms.txt`, custom `404` page with HTTP `404` & `noindex`, trailing-slash `sitemap.xml` & `308` redirects, interactive ADR 0001 walkthrough and `finsim/v1` bench, offline `@fontsource-variable` `next/font/local` fonts, static export via Caddy at root `/` with immutable `/_next/static/*` caching) | Done (`site/`, [#134](https://github.com/mhnuk2007/finsim/issues/134), [#227](https://github.com/mhnuk2007/finsim/pull/227), [#231](https://github.com/mhnuk2007/finsim/pull/231), [#263](https://github.com/mhnuk2007/finsim/issues/263)/[#275](https://github.com/mhnuk2007/finsim/pull/275)/[#284](https://github.com/mhnuk2007/finsim/pull/284)/[#286](https://github.com/mhnuk2007/finsim/pull/286), [#287](https://github.com/mhnuk2007/finsim/issues/287)/[#288](https://github.com/mhnuk2007/finsim/pull/288)) |
| Milestone 1: four sample banks (Java, Python, Node.js, Go), `finsim/v1` minimal contract, payment state machine with `UNKNOWN`, fault injection, `finsim trace`, `finsim verify`, `finsim scenario run`, Web Cockpit, Public Website & Docs Hub, Docker Compose quickstart, hosted `prod` guards | Done (`0` open `milestone-1` issues in [docs/milestone-1-issues.md](docs/milestone-1-issues.md); SEO/a11y & offline font polish completed in [#263](https://github.com/mhnuk2007/finsim/issues/263) and [#287](https://github.com/mhnuk2007/finsim/issues/287)/[#288](https://github.com/mhnuk2007/finsim/pull/288); M2 CLI token & rate-limit follow-ups split to [#280](https://github.com/mhnuk2007/finsim/issues/280) and [#281](https://github.com/mhnuk2007/finsim/issues/281)) |
| Milestone 2: virtual clock, card authorize/capture/refund, double-entry ledger, snapshot/reset, ATM simulation, registry CRUD | In progress (virtual clock core & HTTP API/guard done in [#27](https://github.com/mhnuk2007/finsim/issues/27)/[#185](https://github.com/mhnuk2007/finsim/pull/185) and [#173](https://github.com/mhnuk2007/finsim/issues/173)/[#256](https://github.com/mhnuk2007/finsim/pull/256) per accepted [ADR 0003](docs/adr/0003-virtual-clock-api-and-control-guard.md)/[#186](https://github.com/mhnuk2007/finsim/pull/186) + Cockpit clock header controls in [#264](https://github.com/mhnuk2007/finsim/pull/264); double-entry ledger core & `V9` immutability/run-scoping done in [#28](https://github.com/mhnuk2007/finsim/issues/28)/[#258](https://github.com/mhnuk2007/finsim/pull/258) per [ledger architecture](docs/architecture/ledger.md); ATM participant & partial-dispense backend done in [#33](https://github.com/mhnuk2007/finsim/issues/33)/[#251](https://github.com/mhnuk2007/finsim/pull/251) per accepted [ADR 0002](docs/adr/0002-atm-participant-and-partial-dispense.md); custom network creation & registry lifecycle (`ACTIVE`/`SUSPENDED`, member removal, `finsim.platform.admin-enabled` guard) done in [#205](https://github.com/mhnuk2007/finsim/issues/205)/[#252](https://github.com/mhnuk2007/finsim/pull/252) and [#194](https://github.com/mhnuk2007/finsim/issues/194)/[#271](https://github.com/mhnuk2007/finsim/pull/271) per [ADR 0007](docs/adr/0007-registry-lifecycle-api.md); snapshot/reset engine [#32](https://github.com/mhnuk2007/finsim/issues/32) shipped in [#290](https://github.com/mhnuk2007/finsim/pull/290), [#291](https://github.com/mhnuk2007/finsim/pull/291), [#293](https://github.com/mhnuk2007/finsim/pull/293), and PR 4 per accepted [ADR 0005](docs/adr/0005-simulation-snapshot-reset-restore.md)/[#255](https://github.com/mhnuk2007/finsim/pull/255) ([simulation lifecycle](docs/architecture/simulation-lifecycle.md)), Cockpit snapshot/reset controls [#210](https://github.com/mhnuk2007/finsim/issues/210) (`VirtualClockWidget` landed in `#264`; snapshot/reset unblocked by `#32`), ledger HTTP read APIs [#172](https://github.com/mhnuk2007/finsim/issues/172) & Cockpit ledger view [#211](https://github.com/mhnuk2007/finsim/issues/211) (unblocked by `#258` and accepted [ADR 0006](docs/adr/0006-ledger-read-api.md)/[#260](https://github.com/mhnuk2007/finsim/pull/260)), card auth [#204](https://github.com/mhnuk2007/finsim/issues/204)/[#213](https://github.com/mhnuk2007/finsim/issues/213) (unblocked by `#258`/`#256` and accepted [ADR 0004](docs/adr/0004-card-authorization-lifecycle.md)/[#261](https://github.com/mhnuk2007/finsim/pull/261)), Cockpit ATM UI [#179](https://github.com/mhnuk2007/finsim/issues/179) (Live API unblocked by `#251`), transfer history [#170](https://github.com/mhnuk2007/finsim/issues/170) (Proposed ADR 0008 under review in [#278](https://github.com/mhnuk2007/finsim/pull/278)) / balance inquiry [#171](https://github.com/mhnuk2007/finsim/issues/171), Cockpit registry controls [#212](https://github.com/mhnuk2007/finsim/issues/212) (unblocked by `#271`), Cockpit scenarios [#201](https://github.com/mhnuk2007/finsim/issues/201), CLI `--admin-token` [#280](https://github.com/mhnuk2007/finsim/issues/280), and `prod` transfer rate-limits/cleanup [#281](https://github.com/mhnuk2007/finsim/issues/281) tracked) |
| Milestone 3: disputes, reconciliation, live recording replay | Planned |
| Clearing, RTGS, FX, screening, ISO 20022, billers, fees | Roadmap (help wanted) |

## Quickstart

See [docs/quickstart.md](docs/quickstart.md) for the full step-by-step walkthrough.

### Option A: Complete Multi-Container Stack (Fastest)

Bring up PostgreSQL 17, Bank A, Bank B, Sample ATM (`atm-01`), and the FinSim API with a single command:

```bash
docker compose up -d
```

Verify services:
```bash
curl http://localhost:8080/actuator/health
curl http://localhost:9001/finsim/v1/institution/health
curl http://localhost:9002/finsim/v1/institution/health
curl http://localhost:9005/finsim/v1/institution/health
```

### Option B: Local Gradle Development

If running from source locally:

```bash
# 1. Start PostgreSQL 17
docker compose up -d postgres

# 2. Start the FinSim API (port 8080)
./gradlew :finsim-api:bootRun

# 3. In separate terminals, start Bank A (port 9001), Bank B (port 9002), and optionally Sample ATM (port 9005)
./gradlew :sample-bank-java:bootRun
./gradlew :sample-bank-java:bootRun --args="--spring.profiles.active=bank-b"
./gradlew :sample-atm-java:bootRun

# (Optional: run the Python bank on port 9003 in samples/bank-python, Node bank on port 9012 in samples/bank-node, or Go bank on port 9004 in samples/bank-go)

# 4. Query seeded institutions and the sandbox network using the CLI (supports --json / -j)
./gradlew :finsim-cli:run --args="institutions"
./gradlew :finsim-cli:run --args="networks --id sandbox --json"
```

### Option C: Web Simulation Cockpit (`web/`)

Run the interactive React Flow workbench at `http://localhost:3000` (starts in zero-backend **Demo Mode**, or switch the toggle to **Live API** when `finsim-api` is running; see [`web/README.md`](web/README.md)):

```bash
cd web
npm install
npm run dev
```

### Option D: Public Website & Docs Hub (`site/`)

Run the standalone Next.js marketing site and technical documentation hub at `http://localhost:3001` (leaving port `3000` free for `web/`; see [`site/README.md`](site/README.md)):

```bash
cd site
npm install
npm run dev
```

### Execute Transfers & Inject Faults via the CLI

FinSim's CLI orchestrates transfers, queries execution traces, injects deterministic faults, and resolves pending transactions:

```bash
# 1. Execute payment between Bank A and Bank B
finsim transfer --network sandbox --from bank-a:ACC-1 --to bank-b:ACC-2 --amount 100.00 --currency USD --reference DEMO-001

# 2. Inspect the append-only transfer execution trace
finsim trace <transactionId>

# 3. Inject a deterministic network timeout on Bank B
finsim fault add --target bank-b --type TIMEOUT --times 1

# 4. Attempt transfer: moves safely to UNKNOWN (never falsely marked FAILED or REJECTED)
finsim transfer --network sandbox --from bank-a:ACC-1 --to bank-b:ACC-2 --amount 50.00 --currency USD

# 5. List active fault rules and remove the timeout
finsim fault list
finsim fault remove <faultId>

# 6. Reconcile the hung transfer via participant status query
finsim resolve <transactionId>
finsim trace <transactionId>

# 7. Run a declarative scenario YAML with isolated deterministic replay verification
finsim scenario run docs/scenarios/lost-credit-timeout-and-recovery.yaml --verify-replay
```

## Core concepts

- **Institution:** an independently owned service (bank, merchant, gateway) that implements the `finsim/v1` contract.
- **Network:** a controlled environment where registered institutions can transact.
- **Scheme:** the rules a network applies (currencies, limits, workflow).
- **Contract (`finsim/v1`):** the versioned HTTP/JSON API an institution implements. See [docs/contract-v1.md](docs/contract-v1.md), [contract/finsim-v1.openapi.yaml](contract/finsim-v1.openapi.yaml), and the [canonical API endpoint catalogue](docs/api-catalogue.md).

## What FinSim is not

- Not a real-money system, payment network, or bank.
- Not connected to real sanctions lists, FX feeds, or regulators.
- Not a certification of conformance to any real payment scheme.
- Not a place where uploaded code runs inside the FinSim API process.
- Not hardened for the public internet: there are no user accounts or RBAC. The `prod` profile guards registry and fault-injection routes behind an optional admin token (see [SECURITY.md](SECURITY.md)), but synthetic transfer routes stay open, so treat a public instance as a disposable shared sandbox.

## Academic & Research Use

FinSim is built as a zero-liability, reproducible experimental laboratory for researchers, professors, and university students studying **Distributed Systems**, **Financial Market Infrastructure (FMI)**, **Chaos Engineering**, and **Payment Resilience**.

- **Cite FinSim in Academic Papers:** Scholars are welcome to cite FinSim in theses, conference papers, and technical reports. Use the **"Cite this repository"** button in GitHub's sidebar or see [`CITATION.cff`](CITATION.cff).
- **University Coursework & Lab Projects:** Instructors in Computer Science, Fintech, or Software Engineering can use our ready-made semester lab modules, syllabi, and grading rubrics in the **[Academic & University Lab Guide](docs/academic-lab-guide.md)**.
- **Reproducible Benchmark Environments:** Because all entities are labeled `"provenance": "SYNTHETIC"`, peer reviewers can clone and reproduce chaos injection experiments in under 5 minutes without NDA or banking compliance barriers.

## Contributing

Contributions are welcome. Start with [CONTRIBUTING.md](CONTRIBUTING.md), browse our [Good First Issues](https://github.com/mhnuk2007/finsim/labels/good-first-issue), or check the [contributor issues guide](docs/good-first-issues.md). Project decisions are described in [GOVERNANCE.md](GOVERNANCE.md).

## License

Apache License 2.0. See [LICENSE](LICENSE).
