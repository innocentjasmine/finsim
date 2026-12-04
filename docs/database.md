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
  - Version numbering is globally sequential (`V1`, `V2`, `V3`, `V4`, `V5`, `V6`, `V7`, `V8`, ...) across all modules.
- **Common Audit and Concurrency Columns**: Every persistent entity table maintains:
  - `created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP`
  - `updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP`
  - `version BIGINT NOT NULL DEFAULT 0` for optimistic locking to prevent lost concurrent updates.
- **Strict Provenance Guard**: Tables storing financial or institutional records include a `provenance` column constrained to `'SYNTHETIC'` (`CHECK (provenance = 'SYNTHETIC')`). This prevents synthetic simulation data from ever being confused with live production data.
- **Deterministic Time**: Aggregates such as `Transfer` never call system clock lookups directly (`Instant.now()`). Timestamped operations accept an explicit `Instant` or `Clock`, guaranteeing exact replayability and compatibility with scenario time travelers and `finsim-sim`'s [`VirtualClock`](architecture/virtual-clock.md) (closed [#27](https://github.com/mhnuk2007/finsim/issues/27) in [#185](https://github.com/mhnuk2007/finsim/pull/185)).
- **Slugs vs. UUIDs**: Core financial transactions (`transfers`) and fault configurations (`fault_rules`) use generated identifiers (`VARCHAR(64)`), while registry entities use human-readable slugs (e.g., `bank-a`, `sandbox`) checked with `^[a-z0-9][a-z0-9-]{1,62}$` because they serve as public IDs in CLI commands, configuration files, and REST endpoints.

---

## 2. Table Definitions

### Platform Foundation (`V1__baseline.sql`, `V3__widen_transfer_amount_scale.sql`, `V4__add_fault_rule_seed.sql`)

#### `transfers`
The central aggregate root for payment transfers.

| Column | Type | Constraints | Description |
|---|---|---|---|
| `id` | `VARCHAR(64)` | `PRIMARY KEY` | Transfer transaction identifier (e.g. `tx-01...`) |
| `network_id` | `VARCHAR(64)` | `NOT NULL` | The network where this transfer executes (e.g. `sandbox`) |
| `idempotency_key` | `VARCHAR(128)` | `NOT NULL UNIQUE` | Client-provided idempotency key for network API mutations |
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

*Index*: `idx_transfer_trace_events_transfer_id` on `transfer_id`.

#### `fault_rules`
Simulation rules injected dynamically to simulate real-world network anomalies.

| Column | Type | Constraints | Description |
|---|---|---|---|
| `id` | `VARCHAR(64)` | `PRIMARY KEY` | Unique rule identifier |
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
| `terminal_id` | `VARCHAR(64)` | `NOT NULL` | ATM terminal institution slug (e.g. `atm-01`) |
| `requested_amount` | `NUMERIC(22, 8)` | `NOT NULL` | Requested withdrawal amount |
| `dispensed_amount` | `NUMERIC(22, 8)` | Nullable | Physically dispensed amount once confirmed |
| `unfulfilled_amount` | `NUMERIC(22, 8)` | Nullable | Exact unfulfilled amount (`requested - dispensed`) |
| `currency` | `VARCHAR(3)` | `NOT NULL` | ISO 4217 currency code |
| `hardware_state` | `VARCHAR(32)` | `NOT NULL DEFAULT 'PENDING'` | `PENDING`, `NOT_ATTEMPTED`, `UNKNOWN`, `DIAGNOSTICS_PENDING`, `DISPENSED`, `PARTIALLY_DISPENSED`, or `NOT_DISPENSED` |
| `reason_code` | `VARCHAR(32)` | Nullable | ATM hardware or conflicting outcome reason code |
| `adjustment_transaction_id` | `VARCHAR(64)` | `NOT NULL` | Deterministic adjustment ID (`<transfer_id>-adj`) |
| `adjustment_idempotency_key` | `VARCHAR(128)` | `NOT NULL` | Deterministic adjustment key (`finsim:adjustment:<transfer_id>:reversal`) |
| `conflicting_event_detected` | `BOOLEAN` | `NOT NULL DEFAULT FALSE` | True if conflicting physical outcomes were observed |
| `provenance` | `VARCHAR(32)` | `NOT NULL DEFAULT 'SYNTHETIC' CHECK (provenance = 'SYNTHETIC')` | Synthetic verification marker |
| `version` | `BIGINT` | `NOT NULL DEFAULT 0` | Optimistic locking version |
| `created_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` | Creation timestamp |
| `updated_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` | Last updated timestamp |

---

### Registry Domain (`V2__registry.sql`, expanded in `V8__add_atm_withdrawals_and_registry_expansion.sql`)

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
| `capability` | `TEXT` | `NOT NULL CHECK (capability IN ('ACCOUNT_DEBIT', 'ACCOUNT_CREDIT', 'STATUS_QUERY', 'CASH_DISPENSE'))` | Contract capability |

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

This dynamically spins up a fresh, isolated PostgreSQL 17 container, applies all Flyway migrations (`V1` through `V8`), runs the test suite, and cleanly tears down the container afterward.

### Running with Testcontainers Interactively
You can run the full API application against an ephemeral Testcontainers database without Docker Compose:
```bash
./gradlew :finsim-api:bootTestRun
```
This starts the Spring Boot application on `http://localhost:8080` backed by a temporary Testcontainers PostgreSQL 17 instance.
