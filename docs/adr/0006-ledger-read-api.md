# ADR 0006: Read-Only Double-Entry Ledger HTTP API (`/api/v1/ledger/*`)

- **Status:** Accepted
- **Date:** 2026-12-06
- **Deciders:** @mhnuk2007, @innocentjasmine
- **Comment period ends:** 2026-12-13

*(Note on ADR numbering: ADR `0004` covers Card Authorization lifecycle in [#204](https://github.com/mhnuk2007/finsim/issues/204) / [#261](https://github.com/mhnuk2007/finsim/pull/261), [ADR 0005](0005-simulation-snapshot-reset-restore.md) covers `#32` Simulation Snapshot, Reset and Restore Engine, and [ADR 0007](0007-registry-lifecycle-api.md) covers `#194` Registry Lifecycle API.)*

## Context

Issue [#28](https://github.com/mhnuk2007/finsim/issues/28) (shipped via PR [#258](https://github.com/mhnuk2007/finsim/pull/258) and documented in PR [#259](https://github.com/mhnuk2007/finsim/pull/259)) established the append-only double-entry ledger domain in `finsim-core`, the `io.github.mhnuk2007.finsim.ledger` Spring Modulith module in `finsim-api`, and Flyway `V9__double_entry_ledger.sql` (`accounts`, `journal_entries`, `journal_postings`, PostgreSQL immutability rules, deferred balance constraint trigger, `NUMERIC(22, 8)` precision, `FIXTURE_EQUITY` opening entries, hold reservation fields, and `simulation_run_id` run-scoping aligned with [ADR 0005](0005-simulation-snapshot-reset-restore.md)).

However, `finsim-api` still exposes no HTTP read endpoints for the CLI, Web Simulation Cockpit ([#211](https://github.com/mhnuk2007/finsim/issues/211)), or integration/audit suites to inspect materialized account balances, composite account statements, or balanced journal entries over HTTP. Per `CONTRIBUTING.md`, `GOVERNANCE.md`, and maintainer feedback on [#172](https://github.com/mhnuk2007/finsim/issues/172), adding new `/api/v1/ledger/*` routes and schemas to `contract/finsim-v1.openapi.yaml` requires an ADR defining path structure, composite account addressing, pagination/filtering bounds, deterministic ordering, exact decimal serialization, and error semantics prior to implementation.

Related work: [#28](https://github.com/mhnuk2007/finsim/issues/28) / [#258](https://github.com/mhnuk2007/finsim/pull/258), [#172](https://github.com/mhnuk2007/finsim/issues/172), [#174](https://github.com/mhnuk2007/finsim/issues/174) ([api-catalogue.md](../api-catalogue.md)), [#204](https://github.com/mhnuk2007/finsim/issues/204) ([ADR 0004 (#261)](https://github.com/mhnuk2007/finsim/pull/261)), [#211](https://github.com/mhnuk2007/finsim/issues/211), [#32](https://github.com/mhnuk2007/finsim/issues/32) ([ADR 0005](0005-simulation-snapshot-reset-restore.md)), [ledger.md](../architecture/ledger.md).

## Decision

### 1. Canonical Read-Only `/api/v1/ledger/*` Surface

Expose three read-only endpoints on `finsim-api` under a single canonical `/api/v1/ledger` prefix (with no duplicate `/api/v1/accounts/...` aliases and no HTTP write/mutation endpoints, preserving Locked Rules 5 and 6 that financial postings originate exclusively from domain workflows):

| Method | Path | Purpose | Status Codes |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/ledger/balances` | List/filter materialized per-run account projections (`settledBalance`, `reservedBalance`, `availableBalance`) | `200`, `400` |
| `GET` | `/api/v1/ledger/accounts/{institutionId}/{accountReference}/entries` | Paginated posting statement for a composite `(institutionId, accountReference)` account | `200`, `400`, `404` |
| `GET` | `/api/v1/ledger/transactions/{transactionId}` | Return all balanced `JournalEntry` + `JournalPosting` legs recorded for a transfer or authorization | `200`, `400`, `404` |

### 2. Composite Account Addressing and Run-Scoping (`simulationRunId`)

- Path parameters `{institutionId}` and `{accountReference}` match FinSim's `AccountRef` domain model and `V9` `accounts` composite unique constraint `(simulation_run_id, institution_id, account_reference, currency)`.
- All three endpoints accept an optional `simulationRunId` query parameter (max length 64, non-blank when supplied). When omitted, queries resolve against the active simulation run (`"default-run"` until `#32` introduces dynamic run switching). Allowing explicit `simulationRunId` preserves audit access to historical runs across resets and restores without breaking default callers.

### 3. Query Parameters, Bounds Validation, and `200` vs. `404` Semantics

1. **`GET /api/v1/ledger/balances`**
   - Optional filters: `institutionId` (1..64 chars), `accountReference` (1..64 chars), `currency` (exact ISO-4217 uppercase 3 letters `^[A-Z]{3}$`), `simulationRunId` (1..64 chars), `limit` (integer `1..100`, default `25`), `offset` (integer `>= 0`, default `0`).
   - Returns **`200 OK`** with `{ items, limit, offset, total }`. When no accounts match the filters (or before any postings occur in the run), returns `200 OK` with `items: []` and `total: 0` (never `404`).
   - Deterministic ordering: `institutionId ASC, accountReference ASC, currency ASC, accountId ASC`.

2. **`GET /api/v1/ledger/accounts/{institutionId}/{accountReference}/entries`**
   - Path params: `institutionId` and `accountReference` (non-blank, max 64 chars).
   - Optional filters: `currency` (`^[A-Z]{3}$`), `from` (ISO-8601 `date-time`, inclusive lower bound on `postedAt`), `to` (ISO-8601 `date-time`, inclusive upper bound on `postedAt`), `simulationRunId`, `limit` (`1..100`, default `25`), `offset` (`>= 0`, default `0`).
   - **Validation (`400 INVALID_REQUEST`):** Invalid `currency` pattern, unparseable `from`/`to`, `from > to`, `limit < 1` or `limit > 100`, `offset < 0`, or blank/oversized identifiers return HTTP `400` with OpenAPI `Error` (`code: "INVALID_REQUEST"`).
   - **Not-found (`404 NOT_FOUND`):** If no `accounts` row exists for `(simulationRunId, institutionId, accountReference)` (and for `currency` when a `currency` filter is specified), return HTTP `404` with OpenAPI `Error` (`code: "NOT_FOUND"`).
   - **Deterministic ordering:** `postedAt DESC, id DESC` (where `postedAt` is `journal_entries.created_at` and `id` is `journal_postings.id`), returning `{ simulationRunId, account, items, limit, offset, total }`, where top-level `account` is `AccountRef` (`{ institutionId, accountReference }`) so multi-currency statements without `?currency=` cleanly carry per-item currency. Each item surfaces posting identity (`postingId`, `direction`, `amount`, `currency`, `sequenceNum`) and entry context (`entryId`, `transactionId`, `entryType`, `reversesEntryId`, `virtualTimestamp`, `postedAt`, `description`, `provenance`).

3. **`GET /api/v1/ledger/transactions/{transactionId}`**
   - Path param: `transactionId` (non-blank, max 64 chars); optional `simulationRunId`.
   - **Not-found (`404 NOT_FOUND`):** When no `journal_entries` exist for `(simulationRunId, transactionId)`, return HTTP `404` (`code: "NOT_FOUND"`).
   - **Response (`200 OK`):** Returns `{ simulationRunId, transactionId, entries }` ordered deterministically `postedAt ASC, entryId ASC`, with each entry's postings ordered `sequenceNum ASC`.

- **Error codes:** Reuses existing `ApiErrorCode.INVALID_REQUEST` (`400`) and `ApiErrorCode.NOT_FOUND` (`404`); no new error codes are added.

### 4. Exact Decimal Strings (`NUMERIC(22, 8)`) and Conservation Invariants

- All monetary quantities serialize as **exact decimal strings** scaled to 8 fractional digits (`BigDecimal.setScale(8).toPlainString()`, with `signum() == 0` normalized to `0.00000000`, matching `NUMERIC(22, 8)` and OpenAPI schema rules), never JSON numbers or floats.
- Unlike non-negative `Money.amount` (`^\d+(\.\d{1,8})?$` in `contract/finsim-v1.openapi.yaml`) and `reservedBalance`, materialized `settledBalance` and `availableBalance` may be negative (for example `FIXTURE_EQUITY:OPENING_BALANCE` or unseeded debit mirror accounts) and therefore use a dedicated signed 8-decimal string schema `LedgerSignedAmount` (`^(?!-0\.00000000$)-?(?:0|[1-9][0-9]{0,13})\.[0-9]{8}$`). This permits negative fractional values such as `-0.50000000` and `-0.00000001`, rejects `-0.00000000`, requires exactly 8 fractional digits, and preserves the 14-digit integer boundary (`NUMERIC(22, 8)`). *(The negative lookahead `(?!...)` is valid in ECMA-262 / Spectral / Ajv and Java `Pattern`, though not RE2-based validators.)*
  - *Erratum ([#438](https://github.com/mhnuk2007/finsim/issues/438)):* Replaced the earlier pattern `^(0|-?[1-9]\d{0,13})(\.\d{1,8})?$` which unintentionally rejected negative fractional values between `-1` and `0` and allowed fewer than 8 fractional digits.
- Every returned account projection maintains `availableBalance + reservedBalance == settledBalance` and `provenance: "SYNTHETIC"`.

### 5. Spring Modulith Boundaries and Query Efficiency

- REST controller (`LedgerController`) and scoped exception handler (`LedgerExceptionHandler`) live in `io.github.mhnuk2007.finsim.ledger.web` and depend strictly on `LedgerService` in `io.github.mhnuk2007.finsim.ledger`. All repositories remain package-scoped inside `io.github.mhnuk2007.finsim.ledger.internal`, preserving `ModularityTests` and `ArchitectureRulesTests` (`repositoriesLiveInInternalPackages` and `noFloatingPointInLedger`).
- Paginated queries execute filtering, ordering, `LIMIT`/`OFFSET`, and total counts in PostgreSQL and batch-fetch postings/accounts (`IN (...)` or `JOIN FETCH` equivalents) so responses execute in constant query count without N+1 queries.
- The implementation PR for `#172` will also fold in the PR `#258` / `#260` review follow-ups: drop `@Transactional` on `LedgerService.reverseEntry` (so `postEntry`'s `DataIntegrityViolationException` catch owns the transaction boundary), wrap `captureHold` with `TransactionOperations` + `DataIntegrityViolationException` replay handling, and tighten `LedgerService.listEntriesForTransaction` from `OrderByCreatedAtAsc` to `OrderByCreatedAtAscIdAsc`.

## Alternatives considered

| Option | Why not |
| :--- | :--- |
| Expose endpoints under `/api/v1/accounts/{accountId}/...` using internal UUID primary keys | Callers (`Transfer` API, CLI, Web Cockpit) address accounts by `(institutionId, accountReference, currency)`, and `accounts.id` varies across `simulationRunId`s. Composite addressing matches FinSim's domain contract while keeping `accountId` in response payloads. |
| Expose both `/api/v1/ledger/*` and `/api/v1/accounts/*` aliases | Doubles OpenAPI schemas, test surface, and client ambiguity for identical data. One canonical `/api/v1/ledger/*` hierarchy keeps the contract lean. |
| Return HTTP `404` on empty `/api/v1/ledger/balances` and `200 []` on unknown `/accounts/{...}/entries` | Conflates collection filtering with resource lookup: filtering `/balances` cleanly returns an empty page (`200`), whereas looking up entries for a non-existent `(institutionId, accountReference)` or `transactionId` should surface `404 NOT_FOUND`. |
| Reuse `Money.amount` unsigned pattern for `settledBalance` / `availableBalance` | `FIXTURE_EQUITY` and unseeded mirror debit accounts legitimately hold negative `settledBalance`; rejecting `-` in OpenAPI would break contract validation on valid ledger states. |

## Consequences

- **Easier:** Unblocks `#172` implementation cleanly and provides the exact HTTP contract needed by Web Cockpit Issue `#211` (live balances & ledger inspector) and CLI/end-to-end financial audit assertions, with run-scoped lineage ready for `#32` and signed hold-aware balances ready for `#204`.
- **Harder / riskier:** Querying statements across `(institutionId, accountReference)` spanning multiple currencies joins `journal_postings` to `accounts` and `journal_entries`; proper composite indexes and batch lookups must be verified under PostgreSQL 17 integration tests to prevent N+1 regressions.
- **Migration / docs:** No Flyway schema migration is needed beyond `V9__double_entry_ledger.sql` (unless test-driven indexing suggests an additive non-breaking index). Implementation PR for `#172` will update `contract/finsim-v1.openapi.yaml`, `OpenApiDocumentationTests`, [docs/api-catalogue.md](../api-catalogue.md), [docs/architecture/ledger.md](../architecture/ledger.md), and [docs/roadmap.md](../roadmap.md).
- **Locked rules touched:** Preserves Locked Rules 5, 6, 7, and 9 (`Every posted journal balances`, `Finality is monotonic and append-only`, `Conservation invariants hold`, `Everything simulated is labeled SYNTHETIC`) and `CONTRIBUTING.md` exact-decimal / Spring Modulith standards. Leaves `/finsim/v1/*` participant endpoints unchanged.

## Verification

- **OpenAPI / Contract lint:** Spectral validation (`npx @stoplight/spectral-cli lint --ruleset .spectral.yaml contract/finsim-v1.openapi.yaml`) and `OpenApiDocumentationTests` + `ErrorCodeContractTest` pass.
- **Module & Architecture rules:** `ModularityTests` and `ArchitectureRulesTests` (`repositoriesLiveInInternalPackages` and `noFloatingPointInLedger`) pass.
- **MockMvc & Testcontainers PostgreSQL 17 integration tests (`#172` implementation PR):**
  - `GET /api/v1/ledger/balances` returns `200` with `items: []` on empty runs, filters cleanly by `institutionId`, `accountReference`, `currency`, and `simulationRunId`, paginates (`limit` 1..100, `offset`), serializes 8-decimal strings (including negative `FIXTURE_EQUITY` balances), and returns `400 INVALID_REQUEST` on invalid `currency`/`limit`/`offset`.
  - `GET /api/v1/ledger/accounts/{institutionId}/{accountReference}/entries` returns `404 NOT_FOUND` for unknown accounts/currencies, orders entries deterministically `postedAt DESC, id DESC`, filters `from <= to` (`400 INVALID_REQUEST` when `from > to`), paginates accurately, and issues bounded SQL queries (no N+1).
  - `GET /api/v1/ledger/transactions/{transactionId}` returns `404 NOT_FOUND` for unknown transactions and `200 OK` with balanced `JournalEntry` + ordered `JournalPosting` legs (including reversals and ATM adjustments) as exact decimal strings.
- **Full verification:** `.\scripts\verify.ps1` / `./gradlew spotlessCheck build` passes with DCO sign-off.
