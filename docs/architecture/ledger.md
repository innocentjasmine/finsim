# Double-Entry Ledger Architecture

FinSim implements an append-only, immutable double-entry ledger (`io.github.mhnuk2007.finsim.core` in `finsim-core`, persisted by `io.github.mhnuk2007.finsim.ledger` in `finsim-api`) satisfying **Roadmap Locked Rules 5, 6, 7, and 9** ([roadmap.md](../roadmap.md#7-locked-rules)) and coordinated with **ADR 0005** run-scoped lineage (`simulation_run_id`).

The ledger records platform effects by simulation run. Participant account balances live in independent services. The [read API design](../adr/0006-ledger-read-api.md) is accepted, with implementation tracked in [#172](https://github.com/mhnuk2007/finsim/issues/172) and Cockpit inspection in [#211](https://github.com/mhnuk2007/finsim/issues/211). The Java bank helper `/sample/accounts` only exposes that bank’s balances.

## 1. Core Accounting Model

1. **Journal postings are the sole source of financial truth.** Direct mutation of balances without a balanced journal entry is prohibited.
2. **Per-currency zero-sum invariant:** Every `JournalEntry` balances independently per 3-letter currency before the transaction commits:
   $$\sum_{p \in \text{DEBIT}(c)} p.\text{amount} = \sum_{p \in \text{CREDIT}(c)} p.\text{amount}$$
   Unbalanced submissions fail fast in Java with `UnbalancedJournalException` and are also rejected at commit time by PostgreSQL deferred constraint trigger `chk_journal_postings_balanced`.
3. **Exact fixed-point arithmetic (`NUMERIC(22, 8)`):** All monetary columns and calculations use `BigDecimal` at scale `8` (matching `Money` and Flyway `V3`/`V8`). `ArchitectureRulesTests.noFloatingPointInLedger` forbids `float`, `double`, `Float`, and `Double` anywhere in `..ledger..`.
4. **Reversals & Adjustments:** Historical `journal_entries` and `journal_postings` rows are never modified or deleted. Corrections append a new `JournalEntry` with `entry_type` `'REVERSAL'` or `'ADJUSTMENT'`, `reverses_entry_id` pointing to the original entry, and inverted legs (`DEBIT` <-> `CREDIT`).

## 2. Database Schema & Immutability (`V9__double_entry_ledger.sql`)

| Table | Purpose | Mutability |
| :--- | :--- | :--- |
| `accounts` | Materialized `(simulation_run_id, institution_id, account_reference, currency)` projection with `settled_balance`, `reserved_balance`, `@Version`, and `provenance = 'SYNTHETIC'` | Updated atomically under canonical row-lock order (`FOR UPDATE`) when postings or holds occur |
| `journal_entries` | Atomic journal header (`transaction_id`, `idempotency_key`, `entry_type`, `reverses_entry_id`, `scenario_seed`, `virtual_timestamp`) scoped by `simulation_run_id` | Append-only (`prevent_journal_update` / `prevent_journal_delete` rules; no `updated_at` or `version`) |
| `journal_postings` | Individual positive `DEBIT`/`CREDIT` lines referencing `journal_entries(id)` and `accounts(id)` with `uk_posting_sequence` | Append-only (`prevent_posting_update` / `prevent_posting_delete` rules; deferred balance trigger) |

`V14__enforce_journal_commit_invariants.sql` ([#346](https://github.com/mhnuk2007/finsim/issues/346) / [#406](https://github.com/mhnuk2007/finsim/pull/406)) adds commit-time integrity guarantees on top of `V9` (preflighting existing rows first):

- **Composite foreign keys:** `uk_journal_entries_id_run` on `journal_entries(id, simulation_run_id)` and `uk_accounts_id_run_currency` on `accounts(id, simulation_run_id, currency)` back `fk_postings_entry_run` and `fk_postings_account_run_currency`, ensuring every posting matches its entry's run and its account's run and currency.
- **Entry sealing (`created_xid`):** `journal_entries.created_xid` (`xid8`, default `pg_current_xact_id()`) and `BEFORE INSERT` trigger `trg_journal_postings_entry_unsealed` prevent later transactions from appending even balanced postings to a finalized entry.
- **Completeness at commit:** Deferred `AFTER INSERT` constraint trigger `chk_journal_entry_has_postings` rejects empty entries (`posting_count = 0`). Single-line entries are rejected as unbalanced by `V9`'s `chk_journal_postings_balanced` because `journal_postings` requires `amount > 0`.
- **ATM cash conservation:** `V14` also adds `CHECK` constraints on `atm_withdrawals` ensuring `requested_amount > 0`, non-negative dispensed/unfulfilled amounts, paired nullability, and `dispensed_amount + unfulfilled_amount = requested_amount`.

## 3. Materialized Balance & Conservation Invariants

- **Projection Equivalence:** Within each `simulation_run_id`, every account satisfies:
  $$\text{settled\_balance} \equiv \sum \text{CREDIT} - \sum \text{DEBIT}$$
  verified by `LedgerService.auditRunBalances(simulationRunId)`.
- **Conservation Invariant (Roadmap Correction 2):** `accounts.reserved_balance >= 0`, `available_balance = settled_balance - reserved_balance`, and `available_balance + reserved_balance == settled_balance`.
- **Hold Lifecycle (`placeHold`, `releaseHold`, `captureHold`):** Placing or releasing an authorization hold updates `reserved_balance` without touching `settled_balance`. Capturing a hold atomically releases the held amount (plus any unused `releaseRemainder`) and writes a balanced `HOLD_CAPTURE` journal entry.

## 4. Run-Scoped Lineage (`simulation_run_id`) & `FIXTURE_EQUITY`

Per **ADR 0005** (`#32`) coordination:
- `V9__double_entry_ledger.sql` adds `simulation_run_id` (default `'default-run'`) to `journal_entries`, `journal_postings`, `accounts`, `transfers`, `transfer_trace_events`, and `atm_withdrawals`, and scopes `transfers.idempotency_key`, `journal_entries.idempotency_key`, and `atm_withdrawals.adjustment_idempotency_key` uniqueness to `(simulation_run_id, key)`.
- `SimulationRunContext` and `SimulationLifecycleService` (`#32` PR 2 / [#291](https://github.com/mhnuk2007/finsim/pull/291)) dynamically scope new transfers, ATM withdrawals, traces, and `JournalEntry` postings to the active `simulation_run_id` while resolving pre-existing `UNKNOWN` transfers and confirmations under their originating run ID.
- `LedgerService.postOpeningBalances(...)` funds initial run accounts by posting a balanced `OPENING` journal entry crediting each participant account and debiting `FIXTURE_EQUITY:OPENING_BALANCE` so `SUM(settled_balance)` across all accounts in every run equals zero (`SimulationStartupInitializer` establishes configured `finsim.simulation.baseline-balances` at startup under `V10__simulation_snapshot_reset_restore.sql`).
- `TransferOrchestrator` and `AtmWithdrawalOrchestrator` emit balanced `STANDARD`, `REVERSAL`, and `ADJUSTMENT` entries via `FINSIM_CLEARING:IN_FLIGHT` / `FINSIM_CLEARING:ATM_DISPENSE` as payment/dispense legs commit.
