# Database Architecture and Schema

FinSim uses **PostgreSQL 17** exclusively across all environments. There is no H2 or in-memory dialect fallback in tests or local development, guaranteeing exact SQL dialect parity, constraint enforcement, and transaction semantics everywhere.

---

## 1. Core Principles

- **Schema Ownership via Flyway**: Flyway manages all database migrations across modules. Spring Data JPA / Hibernate runs with `ddl-auto: validate`, ensuring startup immediately fails if JPA entity mappings drift from the migrated schema.
- **Multi-Module Migration Structure**: Flyway migrations are partitioned by the module owning the underlying domain:
  - `finsim-api/src/main/resources/db/migration/V1__baseline.sql`: platform foundation tables (`transfers`, `transfer_stages`, `fault_rules`, legacy baseline).
  - `finsim-registry/src/main/resources/db/migration/V2__registry.sql`: registry tables (`registry_institutions`, `registry_networks`, and relationships).
  - `finsim-api/src/main/resources/db/migration/V3__widen_transfer_amount_scale.sql`: widens `transfers.amount` from `NUMERIC(18, 4)` to `NUMERIC(22, 8)` to align with the 8-decimal Money domain model and high-precision/crypto amounts (closed #46 in #66).
  - `finsim-api/src/main/resources/db/migration/V4__add_fault_rule_seed.sql`: adds `seed` column (`BIGINT`) to `fault_rules` table to enable deterministic pseudo-random number generator (PRNG) evaluation for probabilistic faults (closed #22 in #89).
  - `finsim-api/src/main/resources/db/migration/V5__add_transfer_trace_events.sql`: creates `transfer_trace_events` table to record chronological execution traces across lifecycle stages, state changes, participant outbound HTTP calls with request/response durations, and injected faults (closed #23 in #110).
  - `finsim-api/src/main/resources/db/migration/V6__add_fault_rule_stage_and_behavior.sql`: adds `stage` and `behavior` columns to `fault_rules` so stage-targeted rules and `RESPONSE_LOST_AFTER_PROCESSING` persist cleanly (closed #189 in #239).
  - `finsim-api/src/main/resources/db/migration/V7__add_trace_virtual_at.sql`: adds nullable `virtual_at` column (`TIMESTAMPTZ`) to `transfer_trace_events` for Two-Clocks trace persistence (closed #209 in #241).
  - `finsim-api/src/main/resources/db/migration/V8__add_atm_withdrawals_and_registry_expansion.sql`: expands registry `institution_type` (`ATM`) and `capability` (`CASH_DISPENSE`) constraints and creates `atm_withdrawals` table (#33 / ADR 0002).
  - `finsim-api/src/main/resources/db/migration/V9__double_entry_ledger.sql`: adds `simulation_run_id` run-scoping across `transfers`, `transfer_trace_events`, and `atm_withdrawals`, and creates `accounts`, append-only `journal_entries` & `journal_postings`, immutability rules, and deferred per-currency balance trigger `chk_journal_postings_balanced` (closed #28 in #258; see [architecture/ledger.md](architecture/ledger.md)).
  - `finsim-api/src/main/resources/db/migration/V10__simulation_snapshot_reset_restore.sql`: creates `simulation_state` (single-row active run ID and `ACTIVE` / `RESTORE_PENDING` / `FAILED_RESTORE` lifecycle guard) and `simulation_snapshots` (named simulation snapshots with serialized participant payloads and SHA-256 content checksum) for [#32](https://github.com/mhnuk2007/finsim/issues/32) / [ADR 0005](adr/0005-simulation-snapshot-reset-restore.md) ([#291](https://github.com/mhnuk2007/finsim/pull/291)).
  - `finsim-api/src/main/resources/db/migration/V11__card_authorizations.sql` adds run-scoped authorizations, capture attempts, lifecycle and idempotency events, and the transfer settlement mode for [#204](https://github.com/mhnuk2007/finsim/issues/204).
  - `finsim-api/src/main/resources/db/migration/V12__transfer_history_indexes.sql` adds composite history indexes on `transfers` for run-scoped paginated listing (`GET /api/v1/transfers`) for [#170](https://github.com/mhnuk2007/finsim/issues/170) / [#334](https://github.com/mhnuk2007/finsim/pull/334).
  - `finsim-api/src/main/resources/db/migration/V13__drop_legacy_institutions.sql` drops the orphaned unmapped `institutions` table from `V1__baseline.sql` (superseded by `registry_institutions` in `V2__registry.sql`) for [#62](https://github.com/mhnuk2007/finsim/issues/62).
  - `finsim-api/src/main/resources/db/migration/V14__enforce_journal_commit_invariants.sql` preflights existing rows and adds composite foreign keys (`fk_postings_entry_run`, `fk_postings_account_run_currency`), `journal_entries.created_xid` (`xid8`) with sealing trigger `trg_journal_postings_entry_unsealed`, deferred empty-header completeness trigger `chk_journal_entry_has_postings` (`posting_count = 0`; single-line entries fall through to `V9`'s `chk_journal_postings_balanced`), and `atm_withdrawals` cash conservation `CHECK` constraints for [#346](https://github.com/mhnuk2007/finsim/issues/346) / [#406](https://github.com/mhnuk2007/finsim/pull/406).
  - `finsim-api/src/main/resources/db/migration/V15__capture_settlement_owner.sql`: adds durable capture settlement ownership columns (`settlement_owner`, `settlement_boot`) and the `capture_owner_consistency` `CHECK` constraint on `authorization_captures` so database connections are released during participant calls and interrupted work can be recovered across boots for [#325](https://github.com/mhnuk2007/finsim/issues/325) / [#441](https://github.com/mhnuk2007/finsim/pull/441).
  - `finsim-api/src/main/resources/db/migration/V16__interrupted_simulation_runs.sql`: adds nullable `simulation_state.source_run_id` and creates `simulation_interrupted_runs` so restore and reset keep `RESTORE_PENDING` committed until activation finishes and preserve interrupted transition diagnostics across recovery and startup for [#360](https://github.com/mhnuk2007/finsim/issues/360) / [#473](https://github.com/mhnuk2007/finsim/pull/473).
  - `finsim-api/src/main/resources/db/migration/V17__fault_rule_registration_order.sql` persists [fault rule precedence](contract-v1.md#overlapping-fault-rules). Existing rows receive negative ranks in ascending `created_at`, then `id` order. Restores assign ranks from `-N` through `-1` in snapshot array order. New rules use the positive `fault_rule_registration_seq` sequence. Gaps are harmless.
  - `finsim-registry/src/main/resources/db/migration/V18__add_account_inquiry_capability.sql` expands `chk_registry_institution_capabilities_capability` to allow the optional `ACCOUNT_INQUIRY` capability without modifying existing registrations ([ADR 0009](adr/0009-optional-account-inquiry-capability.md), `#171` Phase 2).
  - Version numbering is globally sequential (`V1`, `V2`, `V3`, `V4`, `V5`, `V6`, `V7`, `V8`, `V9`, `V10`, `V11`, `V12`, `V13`, `V14`, `V15`, `V16`, `V17`, `V18`, ...) across all modules.
- **Common Audit and Concurrency Columns**: Every persistent entity table maintains:
  - `created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP`
  - `updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP`
  - `version BIGINT NOT NULL DEFAULT 0` for optimistic locking to prevent lost concurrent updates.
- **Strict Provenance Guard**: Tables storing financial or institutional records include a `provenance` column constrained to `'SYNTHETIC'` (`CHECK (provenance = 'SYNTHETIC')`). This prevents synthetic simulation data from ever being confused with live production data.
- **Deterministic Time**: Aggregates such as `Transfer` never call system clock lookups directly (`Instant.now()`). Timestamped operations accept an explicit `Instant` or `Clock`, guaranteeing exact replayability and compatibility with scenario time travelers and `finsim-sim`'s [`VirtualClock`](architecture/virtual-clock.md) (closed [#27](https://github.com/mhnuk2007/finsim/issues/27) in [#185](https://github.com/mhnuk2007/finsim/pull/185)).
- **Slugs vs. UUIDs**: Core financial transactions (`transfers`) and fault configurations (`fault_rules`) use generated identifiers (`VARCHAR(64)`), while registry entities use human-readable slugs (e.g., `bank-a`, `sandbox`) checked with `^[a-z0-9][a-z0-9-]{1,62}$` because they serve as public IDs in CLI commands, configuration files, and REST endpoints.

---

## 2. Table Definitions

### Platform Foundation (`V1__baseline.sql`, `V3`–`V9`)

#### `transfers`
The central aggregate root for payment transfers.

| Column | Type | Constraints | Description |
|---|---|---|---|
| `id` | `VARCHAR(64)` | `PRIMARY KEY` | Transfer transaction identifier (e.g. `tx-01...`) |
| `simulation_run_id` | `VARCHAR(64)` | `NOT NULL DEFAULT 'default-run'` | Simulation run scope added in `V9` for replay/reset isolation |
| `network_id` | `VARCHAR(64)` | `NOT NULL` | The network where this transfer executes (e.g. `sandbox`) |
| `idempotency_key` | `VARCHAR(128)` | `NOT NULL` | Client-provided idempotency key (unique per `(simulation_run_id, idempotency_key)` since `V9`) |
| `state` | `VARCHAR(32)` | `NOT NULL` | Aggregate state (`CREATED`, `ACCEPTED`, `IN_PROGRESS`, `COMPLETED`, `REJECTED`, `UNKNOWN`) |
| `current_stage` | `VARCHAR(64)` | Nullable | Current stage name (e.g. `DEBIT_SOURCE`, `CREDIT_DESTINATION`) |
| `from_institution` | `VARCHAR(64)` | `NOT NULL` | Debited institution slug (`bank-a`) |
| `from_account` | `VARCHAR(64)` | `NOT NULL` | Debited account reference (`ACC-1`) |
| `to_institution` | `VARCHAR(64)` | `NOT NULL` | Credited institution slug (`bank-b`) |
| `to_account` | `VARCHAR(64)` | `NOT NULL` | Credited account reference (`ACC-2`) |
| `amount` | `NUMERIC(22, 8)` | `NOT NULL` | Precise monetary amount (supports up to 8 decimal places) |
| `currency` | `VARCHAR(3)` | `NOT NULL` | ISO 4217 three-letter currency code (e.g. `USD`) |
| `reference` | `VARCHAR(140)` | Nullable | Client or payment reference |
| `reason_code` | `VARCHAR(32)` | Nullable | Rejection reason code (e.g. `AM04`, `AC01`, `DUPL`) |
| `emitted_by` | `VARCHAR(32)` | Nullable | Emitter of rejection (`SOURCE`, `DESTINATION`, `FINSIM`) |
| `pending_action` | `VARCHAR(32)` | Nullable | Action required to resolve `UNKNOWN` state (`NONE`, `RETRY_CREDIT`, `REVERSE_DEBIT`, `QUERY_DISPENSE`, `COMPENSATE_UNFULFILLED`) |
| `needs_manual_review` | `BOOLEAN` | `NOT NULL DEFAULT FALSE` | Flag set if resolution / reversal fails and requires intervention |
| `provenance` | `VARCHAR(32)` | `NOT NULL DEFAULT 'SYNTHETIC'` | Safety provenance indicator |
| `version` | `BIGINT` | `NOT NULL DEFAULT 0` | Optimistic locking version |
| `created_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` | Record creation timestamp |
| `updated_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` | Last updated timestamp |

*Constraints & Indexes*: `uk_transfers_run_idempotency` on `(simulation_run_id, idempotency_key)`; `idx_transfers_run_created` on `(simulation_run_id, created_at DESC)`; `idx_transfers_run_history` on `(simulation_run_id, created_at DESC, id DESC)` (`V12`); `idx_transfers_run_network_state_history` on `(simulation_run_id, network_id, state, created_at DESC, id DESC)` (`V12`).

#### `transfer_stages`
Append-only log of every state transition and workflow stage executed for a transfer.

| Column | Type | Constraints | Description |
|---|---|---|---|
| `id` | `BIGINT` | `GENERATED ALWAYS AS IDENTITY PRIMARY KEY` | Sequential event identifier |
| `transfer_id` | `VARCHAR(64)` | `NOT NULL REFERENCES transfers(id) ON DELETE CASCADE` | Associated transfer |
| `stage` | `VARCHAR(64)` | `NOT NULL` | Executed workflow stage |
| `state` | `VARCHAR(32)` | `NOT NULL` | State at this stage |
| `details` | `TEXT` | Nullable | Additional context, error messages, or participant response payload |
| `created_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` | Timestamp of entry creation |

*Index*: `idx_transfer_stages_transfer_id` on `transfer_id`.

#### `transfer_trace_events`
Chronological execution events (`STAGE`, `STATE_CHANGE`, `OUTBOUND_CALL`, `FAULT_INJECTED`, `TIME_ADVANCED`) recorded during transfer lifecycle execution, exposed via `GET /api/v1/transfers/{transactionId}/trace` and CLI `finsim trace --id <id>`.

| Column | Type | Constraints | Description |
|---|---|---|---|
| `id` | `BIGINT` | `GENERATED ALWAYS AS IDENTITY PRIMARY KEY` | Sequential event identifier |
| `transfer_id` | `VARCHAR(64)` | `NOT NULL REFERENCES transfers(id) ON DELETE CASCADE` | Associated transfer |
| `simulation_run_id` | `VARCHAR(64)` | `NOT NULL DEFAULT 'default-run'` | Simulation run scope added in `V9` |
| `kind` | `VARCHAR(32)` | `NOT NULL` | Event discriminator (`STAGE`, `STATE_CHANGE`, `OUTBOUND_CALL`, `FAULT_INJECTED`, `TIME_ADVANCED`) |
| `stage` | `VARCHAR(64)` | Nullable | Transfer workflow stage during event |
| `target` | `VARCHAR(64)` | Nullable | Target participant institution identifier |
| `request_payload` | `TEXT` | Nullable | JSON serialized outbound request body |
| `response_payload` | `TEXT` | Nullable | JSON serialized participant response body |
| `duration_ms` | `BIGINT` | Nullable | Round-trip network latency in milliseconds |
| `fault_id` | `VARCHAR(64)` | Nullable | Injected fault rule identifier |
| `from_state` | `VARCHAR(32)` | Nullable | Prior aggregate state for `STATE_CHANGE` |
| `to_state` | `VARCHAR(32)` | Nullable | Target aggregate state for `STATE_CHANGE` |
| `created_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` | Wall-clock event timestamp |
| `virtual_at` | `TIMESTAMPTZ` | Nullable | Virtual clock simulation timestamp (when executed under `VirtualClock`) |

*Indexes*: `idx_transfer_trace_events_transfer_id` on `transfer_id`; `idx_transfer_trace_events_run_transfer` on `(simulation_run_id, transfer_id)`.

#### `fault_rules`
Simulation rules injected dynamically to simulate real-world network anomalies.

| Column | Type | Constraints | Description |
|---|---|---|---|
| `id` | `VARCHAR(64)` | `PRIMARY KEY` | Unique rule identifier |
| `registration_order` | `BIGINT` | `NOT NULL` | Ascending evaluation order, with `id` as final tie-breaker |
| `target_institution` | `VARCHAR(64)` | `NOT NULL` | Target institution slug to intercept |
| `fault_type` | `VARCHAR(32)` | `NOT NULL` | `DELAY`, `TIMEOUT`, or `DUPLICATE_DELIVERY` |
| `delay_ms` | `INTEGER` | Nullable | Milliseconds of simulated delay |
| `probability` | `DOUBLE PRECISION` | `NOT NULL DEFAULT 1.0` | Probability between 0.0 and 1.0 |
| `remaining_count` | `INTEGER` | Nullable | Executions remaining before expiration (null = infinite) |
| `seed` | `BIGINT` | Nullable | Deterministic PRNG seed for reproducible probabilistic fault injection (issue #22) |
| `stage` | `VARCHAR(64)` | Nullable | Optional workflow stage filter (e.g. `DEBIT`, `CREDIT`, `REVERSAL`, or concrete stage) |
| `behavior` | `VARCHAR(48)` | `NOT NULL DEFAULT 'BEFORE_PROCESSING'` | Delivery behavior (`BEFORE_PROCESSING` or `RESPONSE_LOST_AFTER_PROCESSING`) |
| `version` | `BIGINT` | `NOT NULL DEFAULT 0` | Optimistic locking version |
| `created_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` | Creation timestamp |
| `updated_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` | Last updated timestamp |

#### `atm_withdrawals` (`V8__add_atm_withdrawals_and_registry_expansion.sql`)
1:1 companion state for ATM cash withdrawals backed by a `transfers` aggregate root (Issue #33, ADR 0002).

| Column | Type | Constraints | Description |
|---|---|---|---|
| `transfer_id` | `VARCHAR(64)` | `PRIMARY KEY REFERENCES transfers(id) ON DELETE CASCADE` | Backing transfer ID (`tx-...`, `<= 60` chars) |
| `simulation_run_id` | `VARCHAR(64)` | `NOT NULL DEFAULT 'default-run'` | Simulation run scope added in `V9` |
| `terminal_id` | `VARCHAR(64)` | `NOT NULL` | ATM terminal institution slug (e.g. `atm-01`) |
| `requested_amount` | `NUMERIC(22, 8)` | `NOT NULL` | Requested withdrawal amount |
| `dispensed_amount` | `NUMERIC(22, 8)` | Nullable | Physically dispensed amount once confirmed |
| `unfulfilled_amount` | `NUMERIC(22, 8)` | Nullable | Exact unfulfilled amount (`requested - dispensed`) |
| `currency` | `VARCHAR(3)` | `NOT NULL` | ISO 4217 currency code |
| `hardware_state` | `VARCHAR(32)` | `NOT NULL DEFAULT 'PENDING'` | `PENDING`, `NOT_ATTEMPTED`, `UNKNOWN`, `DIAGNOSTICS_PENDING`, `DISPENSED`, `PARTIALLY_DISPENSED`, or `NOT_DISPENSED` |
| `reason_code` | `VARCHAR(32)` | Nullable | ATM hardware or conflicting outcome reason code |
| `adjustment_transaction_id` | `VARCHAR(64)` | `NOT NULL` | Deterministic adjustment ID (`<transfer_id>-adj`) |
| `adjustment_idempotency_key` | `VARCHAR(128)` | `NOT NULL` | Deterministic adjustment key (`finsim:adjustment:<transfer_id>:reversal`; unique per `(simulation_run_id, adjustment_idempotency_key)` since `V9`) |
| `conflicting_event_detected` | `BOOLEAN` | `NOT NULL DEFAULT FALSE` | True if conflicting physical outcomes were observed |
| `provenance` | `VARCHAR(32)` | `NOT NULL DEFAULT 'SYNTHETIC' CHECK (provenance = 'SYNTHETIC')` | Synthetic verification marker |
| `version` | `BIGINT` | `NOT NULL DEFAULT 0` | Optimistic locking version |
| `created_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` | Creation timestamp |
| `updated_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` | Last updated timestamp |

*Constraints & Indexes*: `uk_atm_withdrawals_run_adj_key` on `(simulation_run_id, adjustment_idempotency_key)`; `idx_atm_withdrawals_run_id` on `simulation_run_id`.

---

### Double-Entry Ledger (`V9__double_entry_ledger.sql`)

Added in Issue [#28](https://github.com/mhnuk2007/finsim/issues/28) / PR [#258](https://github.com/mhnuk2007/finsim/pull/258) (see [architecture/ledger.md](architecture/ledger.md) for accounting invariants, clearing accounts, and hold lifecycle).

#### `accounts`
Materialized run-scoped balance projections addressed by `(simulation_run_id, institution_id, account_reference, currency)`.

| Column | Type | Constraints | Description |
|---|---|---|---|
| `id` | `VARCHAR(64)` | `PRIMARY KEY` | Internal account projection identifier |
| `simulation_run_id` | `VARCHAR(64)` | `NOT NULL DEFAULT 'default-run'` | Simulation run scope |
| `institution_id` | `VARCHAR(64)` | `NOT NULL` | Owning institution or synthetic ledger namespace (e.g. `bank-a`, `FINSIM_CLEARING`, `FIXTURE_EQUITY`) |
| `account_reference` | `VARCHAR(64)` | `NOT NULL` | Account reference (`ACC-1`, `IN_FLIGHT`, `ATM_DISPENSE`, `OPENING_BALANCE`) |
| `currency` | `VARCHAR(3)` | `NOT NULL` | ISO 4217 currency code |
| `settled_balance` | `NUMERIC(22, 8)` | `NOT NULL DEFAULT 0.00000000` | Settled ledger balance |
| `reserved_balance` | `NUMERIC(22, 8)` | `NOT NULL DEFAULT 0.00000000 CHECK (reserved_balance >= 0)` | Active reservation/hold amount (`available = settled_balance - reserved_balance`) |
| `provenance` | `VARCHAR(32)` | `NOT NULL DEFAULT 'SYNTHETIC' CHECK (provenance = 'SYNTHETIC')` | Synthetic verification marker |
| `version` | `BIGINT` | `NOT NULL DEFAULT 0` | Optimistic locking version |
| `created_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` | Creation timestamp |
| `updated_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` | Last update timestamp |

*Constraints & Indexes*: `uk_accounts_run_composite` on `(simulation_run_id, institution_id, account_reference, currency)`; `idx_accounts_run_institution` on `(simulation_run_id, institution_id, account_reference)`.

#### `journal_entries`
Append-only header records for balanced double-entry transactions (intentionally omits `updated_at` and `version`; protected by PostgreSQL `DO INSTEAD NOTHING` update/delete rules).

| Column | Type | Constraints | Description |
|---|---|---|---|
| `id` | `VARCHAR(64)` | `PRIMARY KEY` | Unique journal entry identifier |
| `simulation_run_id` | `VARCHAR(64)` | `NOT NULL DEFAULT 'default-run'` | Simulation run scope |
| `transaction_id` | `VARCHAR(64)` | `NOT NULL` | Correlated transfer, ATM, or authorization ID |
| `idempotency_key` | `VARCHAR(128)` | `NOT NULL` | Run-scoped journal idempotency key (`uk_journal_entries_run_idempotency`) |
| `entry_type` | `VARCHAR(32)` | `NOT NULL CHECK (entry_type IN ('STANDARD', 'OPENING', 'ADJUSTMENT', 'REVERSAL', 'HOLD_CAPTURE'))` | Journal entry classification |
| `reverses_entry_id` | `VARCHAR(64)` | `REFERENCES journal_entries(id)` (Nullable) | Optional prior entry reversed by a `REVERSAL` entry |
| `scenario_seed` | `BIGINT` | Nullable | Optional deterministic scenario seed |
| `virtual_timestamp` | `TIMESTAMPTZ` | `NOT NULL` | Virtual clock business instant of the posting |
| `created_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` | Wall-clock creation timestamp |
| `description` | `TEXT` | `NOT NULL` | Human-readable ledger entry description |
| `provenance` | `VARCHAR(32)` | `NOT NULL DEFAULT 'SYNTHETIC' CHECK (provenance = 'SYNTHETIC')` | Synthetic verification marker |

*Indexes*: `idx_journal_entries_run_tx` on `(simulation_run_id, transaction_id)`; `idx_journal_entries_reverses` on `reverses_entry_id`.

#### `journal_postings`
Append-only debit/credit posting lines (the sole source of financial truth), protected by PostgreSQL `DO INSTEAD NOTHING` update/delete rules and the `DEFERRABLE INITIALLY DEFERRED` constraint trigger `chk_journal_postings_balanced` enforcing per-currency zero-sum balance (`SUM(DEBIT) - SUM(CREDIT) = 0`).

| Column | Type | Constraints | Description |
|---|---|---|---|
| `id` | `VARCHAR(64)` | `PRIMARY KEY` | Unique posting line identifier |
| `simulation_run_id` | `VARCHAR(64)` | `NOT NULL DEFAULT 'default-run'` | Simulation run scope |
| `journal_entry_id` | `VARCHAR(64)` | `NOT NULL REFERENCES journal_entries(id)` | Parent journal entry |
| `account_id` | `VARCHAR(64)` | `NOT NULL REFERENCES accounts(id)` | Target account projection |
| `direction` | `VARCHAR(6)` | `NOT NULL CHECK (direction IN ('DEBIT', 'CREDIT'))` | Posting side |
| `amount` | `NUMERIC(22, 8)` | `NOT NULL CHECK (amount > 0)` | Strictly positive monetary amount |
| `currency` | `VARCHAR(3)` | `NOT NULL` | ISO 4217 currency code |
| `sequence_num` | `INT` | `NOT NULL` | Ordering within entry (`uk_posting_sequence` on `(journal_entry_id, sequence_num)`) |
| `provenance` | `VARCHAR(32)` | `NOT NULL DEFAULT 'SYNTHETIC' CHECK (provenance = 'SYNTHETIC')` | Synthetic verification marker |
| `created_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` | Wall-clock creation timestamp |

*Indexes*: `idx_postings_account` on `(account_id, currency)`; `idx_postings_run_account` on `(simulation_run_id, account_id, currency)`.

---

### Card Authorizations (V11)

- `authorizations` stores the cardholder, merchant, state, virtual deadline, and scale-8 monetary amounts for each run. Its composite primary key is `(simulation_run_id, id)`. The runtime serializes monetary transitions with row locks.
- `authorization_captures` records each attempt's stable transfer ID, amount, outcome, and final-capture flag. A partial unique index allows one unsettled attempt per authorization. Restored holds retain their completed transfer links to historical runs. `V15__capture_settlement_owner.sql` adds `settlement_owner` (`UUID`), `settlement_boot` (`VARCHAR(64)`), and `capture_owner_consistency` (`CHECK` requiring both columns to be either both `NULL` or both non-`NULL` with `outcome IN ('PENDING', 'UNKNOWN')` and a non-`NULL` `idempotency_key`).
- `authorization_events` stores virtual and wall timestamps, request fingerprints, and the original idempotent responses. Create keys are unique within the run. Capture and void share a key namespace within each authorization and run.
- `transfers.settles_authorization_hold` routes successful local settlement through the hold owner. Its default preserves ordinary transfer accounting for existing rows.

### Simulation Lifecycle & Snapshots (`V10__simulation_snapshot_reset_restore.sql`)

Added in Issue [#32](https://github.com/mhnuk2007/finsim/issues/32) / PR [#291](https://github.com/mhnuk2007/finsim/pull/291) per Accepted [ADR 0005](adr/0005-simulation-snapshot-reset-restore.md).

#### `simulation_state`
Single-row pointer tracking the active `simulation_run_id`, boot affinity, and lifecycle recovery status (`CHECK (id = 1)`). Startup and lifecycle transitions serialize on PostgreSQL transaction advisory lock `pg_advisory_xact_lock` (`0x46494E53494D3332`).

| Column | Type | Constraints | Description |
|---|---|---|---|
| `id` | `INT` | `PRIMARY KEY CHECK (id = 1)` | Singleton row guard |
| `active_run_id` | `VARCHAR(64)` | `NOT NULL` | Active `simulation_run_id` while `ACTIVE`; **target** run ID while `RESTORE_PENDING` or `FAILED_RESTORE` (`V16`) |
| `source_run_id` | `VARCHAR(64)` | Nullable | Live run ID at the start of a transition (`V16`); cleared to `NULL` on clean `ACTIVE` and left `NULL` for pre-`V16` legacy rows |
| `lifecycle_status` | `VARCHAR(32)` | `NOT NULL CHECK (lifecycle_status IN ('ACTIVE', 'RESTORE_PENDING', 'FAILED_RESTORE'))` | Lifecycle guard state (`RESTORE_PENDING` stays committed through participant activation; `FAILED_RESTORE` blocks mutations until recovery reset) |
| `boot_id` | `VARCHAR(64)` | `NOT NULL` | Originating JVM boot identifier |
| `updated_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` | Last update timestamp |

#### `simulation_snapshots`
Persisted named simulation snapshots carrying source lineage, boot affinity, serialized ledger/fault/PRNG/clock payload, and SHA-256 content checksum.

| Column | Type | Constraints | Description |
|---|---|---|---|
| `snapshot_id` | `VARCHAR(64)` | `PRIMARY KEY` | Generated snapshot identifier (`snap-...`) |
| `name` | `VARCHAR(128)` | `NOT NULL` | Human-readable snapshot name |
| `description` | `TEXT` | Nullable | Optional operator description |
| `source_run_id` | `VARCHAR(64)` | `NOT NULL` | `simulation_run_id` active when captured |
| `boot_id` | `VARCHAR(64)` | `NOT NULL` | Boot identifier validated against in-memory `VirtualClock` compatibility |
| `virtual_timestamp` | `TIMESTAMPTZ` | `NOT NULL` | Virtual clock instant at capture time |
| `payload_json` | `TEXT` | `NOT NULL` | Deterministic JSON payload covering clock metadata, accounts/holds, active `fault_rules`, and versioned per-rule PRNG cursors |
| `checksum_sha256` | `VARCHAR(64)` | `NOT NULL` | Constant-time verified SHA-256 hex digest of `payload_json` |
| `created_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` | Creation timestamp |

*Index*: `idx_simulation_snapshots_created_at` on `created_at DESC`.

The snapshot writer stores `schemaVersion: 2`. Each value in `faultPrngStates` has exactly four integer fields. `version: 2` identifies the Java generator format, `seed` is the original signed 64-bit seed, `drawIndex` counts successful public draws (a nonnegative signed 64-bit value), and `cursor` is the unsigned 48-bit state before the next generator step.

The reader also accepts schema 1 with exactly `{seed, drawIndex}` per rule, interpreted as double-only history. Both schemas require the map, which may be empty. Restore rejects unsupported versions, missing or mixed fields, duplicates and invalid values before changing the run. The checksum, current boot and in-memory clock image are still required. No table migration or rewrite of stored snapshots is needed. See [simulation lifecycle](architecture/simulation-lifecycle.md#fault-generator-replay).

#### `simulation_interrupted_runs` (`V16__interrupted_simulation_runs.sql`)
Archives the superseded `RESTORE_PENDING` or `FAILED_RESTORE` row from `simulation_state` inside the same transaction that startup initialization or a recovery reset replaces it, so abandoned activations remain distinguishable from successful runs.

| Column | Type | Constraints | Description |
|---|---|---|---|
| `target_run_id` | `VARCHAR(64)` | `PRIMARY KEY` | Interrupted transition target run ID (`simulation_state.active_run_id`) |
| `source_run_id` | `VARCHAR(64)` | Nullable | Live run ID when the transition began (`NULL` for pre-`V16` legacy rows) |
| `boot_id` | `VARCHAR(64)` | `NOT NULL` | Originating JVM boot identifier |
| `lifecycle_status` | `VARCHAR(32)` | `NOT NULL CHECK (lifecycle_status IN ('RESTORE_PENDING', 'FAILED_RESTORE'))` | Last durable status before superseding |
| `updated_at` | `TIMESTAMPTZ` | `NOT NULL` | Timestamp of the last durable state update |
| `superseded_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` | When startup or recovery reset archived the row |

---

### Registry Domain (`V2__registry.sql`, expanded in `V8__add_atm_withdrawals_and_registry_expansion.sql` and `V18__add_account_inquiry_capability.sql`)

#### `registry_institutions`
Institutions registered on the FinSim platform.

| Column | Type | Constraints | Description |
|---|---|---|---|
| `institution_id` | `TEXT` | `PRIMARY KEY CHECK (institution_id ~ '^[a-z0-9][a-z0-9-]{1,62}$')` | Human-readable institution slug |
| `name` | `TEXT` | `NOT NULL` | Descriptive institution name |
| `institution_type` | `TEXT` | `NOT NULL CHECK (institution_type IN ('BANK', 'MERCHANT', 'PAYMENT_GATEWAY', 'ATM', 'CUSTOM'))` | Role of institution |
| `base_url` | `TEXT` | `NOT NULL` | HTTP base URL of participant contract API |
| `status` | `TEXT` | `NOT NULL CHECK (status IN ('ACTIVE', 'SUSPENDED'))` | Institution operational state |
| `provenance` | `TEXT` | `NOT NULL DEFAULT 'SYNTHETIC' CHECK (provenance = 'SYNTHETIC')` | Synthetic verification marker |
| `version` | `BIGINT` | `NOT NULL DEFAULT 0` | Optimistic locking version |
| `created_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT now()` | Registration timestamp |
| `updated_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT now()` | Last update timestamp |

#### `registry_institution_capabilities`
Normalized table of participant capabilities declared by registered institutions.

| Column | Type | Constraints | Description |
|---|---|---|---|
| `institution_id` | `TEXT` | `NOT NULL REFERENCES registry_institutions(institution_id) ON DELETE CASCADE` | Associated institution |
| `capability` | `TEXT` | `NOT NULL CHECK (capability IN ('ACCOUNT_DEBIT', 'ACCOUNT_CREDIT', 'STATUS_QUERY', 'CASH_DISPENSE', 'ACCOUNT_INQUIRY'))` | Contract capability |

*Primary Key*: `(institution_id, capability)`.

#### `registry_networks`
Isolated network environments (e.g. `sandbox`).

| Column | Type | Constraints | Description |
|---|---|---|---|
| `network_id` | `TEXT` | `PRIMARY KEY CHECK (network_id ~ '^[a-z0-9][a-z0-9-]{1,62}$')` | Unique network slug |
| `name` | `TEXT` | `NOT NULL` | Descriptive network name |
| `provenance` | `TEXT` | `NOT NULL DEFAULT 'SYNTHETIC' CHECK (provenance = 'SYNTHETIC')` | Synthetic verification marker |
| `version` | `BIGINT` | `NOT NULL DEFAULT 0` | Optimistic locking version |
| `created_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT now()` | Creation timestamp |
| `updated_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT now()` | Last update timestamp |

#### `registry_network_currencies`
Currencies supported by a network.

| Column | Type | Constraints | Description |
|---|---|---|---|
| `network_id` | `TEXT` | `NOT NULL REFERENCES registry_networks(network_id) ON DELETE CASCADE` | Associated network |
| `currency` | `TEXT` | `NOT NULL CHECK (currency ~ '^[A-Z]{3}$')` | ISO 4217 currency code |

*Primary Key*: `(network_id, currency)`.

#### `registry_network_members`
Mapping of institutions to the networks they belong to.

| Column | Type | Constraints | Description |
|---|---|---|---|
| `network_id` | `TEXT` | `NOT NULL REFERENCES registry_networks(network_id) ON DELETE CASCADE` | Network |
| `institution_id` | `TEXT` | `NOT NULL REFERENCES registry_institutions(institution_id)` | Member institution |
| `joined_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT now()` | Timestamp when institution joined |

*Primary Key*: `(network_id, institution_id)`.

---

## 3. Database Execution & Testing

### Local Development via Docker Compose
Start PostgreSQL alone from the root Compose configuration:
```bash
docker compose up -d postgres
```
This spins up PostgreSQL 17 on host port **`5433`** (mapped from container port `5432` to avoid conflicting with any default local PostgreSQL instance on `5432`). Default credentials:
- Database: `finsim`
- User: `finsim`
- Password: `finsim`
- URL: `jdbc:postgresql://localhost:5433/finsim`

To start the complete default local stack instead, run `docker compose up -d` from the repository root. Optional sample banks and the Cockpit use the profiles documented in [quickstart.md](quickstart.md).

### Automated Tests via Testcontainers
Integration tests (e.g., in `finsim-api`) do not require a manually running database. Instead, they use Spring Boot's `@ServiceConnection` and Testcontainers:

```java
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {
  @Bean
  @ServiceConnection
  PostgreSQLContainer<?> postgresContainer() {
    return new PostgreSQLContainer<>("postgres:17-alpine");
  }
}
```

This dynamically spins up a fresh, isolated PostgreSQL 17 container, applies all Flyway migrations (`V1` through `V18`), runs the test suite, and cleanly tears down the container afterward.

### Running with Testcontainers Interactively
You can run the full API application against an ephemeral Testcontainers database without Docker Compose:
```bash
./gradlew :finsim-api:bootTestRun
```
This starts the Spring Boot application on `http://localhost:8080` backed by a temporary Testcontainers PostgreSQL 17 instance.

### Pre-V13 Legacy `institutions` Preflight & Archive Procedure
`V13__drop_legacy_institutions.sql` drops the unused `institutions` table from `V1__baseline.sql` (superseded by `registry_institutions` in `V2__registry.sql`). Before upgrading a deployed database from `V12` or earlier to `V13+`, pause writes to the database, check for any legacy rows, and archive them into a **new** table (omitting `IF NOT EXISTS` so a stale archive from an earlier attempt fails safely instead of silently skipping the copy):

```sql
-- 1. With writes paused, check whether legacy rows exist.
SELECT COUNT(*) FROM institutions;

-- 2. If non-zero, archive to a fresh snapshot table (fails if the table already exists).
--    Use a unique suffix (e.g. institutions_legacy_archive_20261230) when re-running.
CREATE TABLE institutions_legacy_archive AS
SELECT *, CURRENT_TIMESTAMP AS archived_at
FROM institutions;

-- 3. Verify archived row count and legacy identities match before running V13.
SELECT id, name, status FROM institutions_legacy_archive ORDER BY id;

-- 4. Confirm registry_institutions holds all active participants before proceeding.
SELECT institution_id, status, base_url FROM registry_institutions ORDER BY institution_id;
```

Do not rewrite or edit already-applied Flyway migrations; run the upgrade forward so Flyway checksums remain intact. `PopulatedMigrationUpgradeTests` verifies both `V8 -> current` and `V12 -> current` populated upgrades against PostgreSQL 17, including the archive step surviving `V13`.
