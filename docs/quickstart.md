# Quickstart

> **Status: Milestone 1 complete; Milestone 2 core foundations active (`V1`–`V18`).**
> The database, FinSim platform API, institution registry, payment transfer orchestration (`POST /api/v1/networks/{networkId}/transfers`), paginated transfer history (`GET /api/v1/transfers`), ATM withdrawal orchestration (`POST /api/v1/networks/{networkId}/atm/withdrawals`), reconciliation resolution (`POST /api/v1/transfers/{transactionId}/resolve`), trace recording (`GET /api/v1/transfers/{transactionId}/trace`), fault injection (`POST/GET/DELETE /api/v1/faults`), virtual clock API (`GET/POST /api/v1/clock*`), double-entry ledger core (`V9`), simulation snapshot/reset engine (`V10`, `/api/v1/simulations/*`), platform-managed card authorizations (`V11`, `/api/v1/authorizations*`), property-based chaos testing (#24), CLI commands, Web Simulation Cockpit (`web/`), four sample banks (Java, Python, Node.js, Go), and the Java sample ATM (`atm-01`) are **runnable today**.
> Track remaining Milestone 2 work and open correctness/usability/performance issues in [Master Tracker #300](https://github.com/mhnuk2007/finsim/issues/300), [milestone-1-issues.md](milestone-1-issues.md), and [good-first-issues.md](good-first-issues.md).

## Choose a path

- **Browser only.** Open [Demo Mode](https://finsim.mhnuk2007.tech/cockpit/?tab=workbench&mode=demo&network=sandbox) in a fresh tab. Check the mode, choose **Lost Ack After Processing ($50)**, then **Run Preset** once, and inspect `UNKNOWN`. Choose **Resolve Transfer**. The recipient stays at $550. Reset only affects the local demo. For a separate $100 experiment, [compare lost requests and lost replies](#recovery-cases).
- **Offline Java scenario.** With Git and JDK 21, skip Docker. [Install the CLI](#cli-setup), then [verify the scenario](#offline-replay).
- **Local HTTP stack.** Start Compose below, [install the CLI](#cli-setup) and [resolve a lost reply](#local-recovery). Use a private stack with no other test traffic. Other sections are optional exercises.

Run local commands from the checkout root. Use another terminal for long-running services. If you have no checkout yet, run

```bash
git clone https://github.com/mhnuk2007/finsim.git
cd finsim
```

See [known limitations](known-limitations.md) for differences in balances, replay and snapshots.

<a id="recovery-cases"></a>

## Compare four timeout cases

Start each run in a fresh [Demo Workbench](https://finsim.mhnuk2007.tech/cockpit/?tab=workbench&mode=demo&network=sandbox) tab. Confirm **Demo Mode** and **sandbox**. These cases use the standard $100 form. The $50 preset above sends a different payment.

1. Open **Fault Rules**. Select **Target Institution** `bank-a` for `DEBIT` or `bank-b` for `CREDIT`. Choose **Fault Type** `TIMEOUT`, the **Workflow Stage** and **Delivery Behavior** from one row below. Set **Times** and **Probability** to 1. Choose **Inject Fault Rule**.
2. In **Workbench**, send USD 100.00 from `bank-a:ACC-1` to `bank-b:ACC-2` using **Send Transfer**. Save the transaction ID. All four cases enter `UNKNOWN`.
3. Check both balances, choose **Resolve Transfer** once and compare the trace and final balances with that row. Use the original transfer ID throughout.

Balances are sender / recipient in USD. The initial balances are 1,000 / 500.

| Stage | Delivery behavior | While `UNKNOWN` | Evidence and action during resolution | Final state | Final balances |
| --- | --- | --- | --- | --- | --- |
| `DEBIT` | `BEFORE_PROCESSING` | 1,000 / 500 | Source returns 404. Stop before credit. | `REJECTED` (`FINSIM_TIMEOUT`) | 1,000 / 500 |
| `DEBIT` | `RESPONSE_LOST_AFTER_PROCESSING` | 900 / 500 | Debit confirmed, credit missing. Send the credit. | `COMPLETED` | 900 / 600 |
| `CREDIT` | `BEFORE_PROCESSING` | 900 / 500 | Debit confirmed, credit missing. Retry with the same credit key. | `COMPLETED` | 900 / 600 |
| `CREDIT` | `RESPONSE_LOST_AFTER_PROCESSING` | 900 / 600 | Both legs confirmed. No new credit. | `COMPLETED` | 900 / 600 |

All four final totals are $1,500. The recipient balance tells you whether the transfer actually settled. If either status lookup is unavailable or still pending, keep the transfer `UNKNOWN` and check again later. A definitive credit refusal after a confirmed debit requires a [reversal](contract-v1.md#pending-reversals).

The [shared JSON fixture](../contract/fixtures/adr0001-unknown-recovery-cases.json) supplies the expectations for the Demo, Java simulator and Spring Boot stub-bank tests. For the CLI use the separate [offline YAML scenario](#offline-replay), which has its own balances.

## Prerequisites

- **Docker and Docker Compose** (for PostgreSQL)
- **Java 21+** (for building FinSim and Java sample bank from source)
- **Node.js 20+** (optional, for running the Node sample bank or `web/` Simulation Cockpit)
- **Python 3.11+** (optional, for running the Python sample bank)
- **Go 1.22+** (optional, for running the Go sample bank)
- **Git**

---

## 1. Start the System

You can run FinSim either as a full containerized multi-service stack using Docker Compose, or locally via Gradle.

### Option A: Full stack with Docker Compose

To bring up the entire platform — PostgreSQL 17, FinSim API, Bank A, Bank B, and Sample ATM (`atm-01`) — with a single command:

```bash
docker compose up -d --wait
```

This orchestrates:
- **`postgres`** (PostgreSQL 17, host port `5433`, internal port `5432`)
- **`bank-a`** (Sample Bank A in Java, port `9001`)
- **`bank-b`** (Sample Bank B in Java, port `9002`)
- **`atm-01`** (Sample ATM terminal in Java, port `9005`)
- **`finsim-api`** (FinSim Platform API, port `8080`, with database and seed endpoints configured)

Verify the stack health:
```bash
docker compose ps
# Verify individual services:
curl http://localhost:8080/actuator/health
curl http://localhost:9001/finsim/v1/institution/health
curl http://localhost:9002/finsim/v1/institution/health
curl http://localhost:9005/finsim/v1/institution/health
```

Optional sample-bank and Cockpit services are available through profiles. Each bank remains independent of the default Java bank routing:

```bash
docker compose --profile bank-python up -d bank-python  # port 9003
docker compose --profile bank-go up -d bank-go          # port 9004
docker compose --profile bank-node up -d bank-node      # port 9012
docker compose --profile web up -d finsim-web           # http://localhost:3000
```

Each sample participant exposes `/finsim/v1/institution/health`. Register an optional bank with the API and join it to `sandbox` manually when needed. The default stack seeds and routes through Java `bank-a`, `bank-b`, and `atm-01`.

### Option B: Local Gradle Development (Database in Docker)

If developing locally:

```bash
# 1. Start PostgreSQL 17 container on port 5433
docker compose up -d postgres

# 2. Start the FinSim API (runs on http://localhost:8080)
./gradlew :finsim-api:bootRun
```

### Option C: Using Testcontainers (No pre-existing DB needed)

```bash
# Starts FinSim API attached to an ephemeral Testcontainers PostgreSQL 17 container
./gradlew :finsim-api:bootTestRun
```

Verify that FinSim is healthy:

```bash
curl http://localhost:8080/actuator/health
# {"status":"UP"}
```

Flyway applies database migrations from `V1__baseline.sql` through `V18__add_account_inquiry_capability.sql`. With seeding enabled, Spring Boot runs [RegistrySeeder](../finsim-registry/src/main/java/io/github/mhnuk2007/finsim/registry/internal/RegistrySeeder.java) to create the USD `sandbox` network and register `bank-a` and `bank-b` as members. The `docker` profile also seeds `atm-01`.

---

## 2. Start the Sample Participants

Skip this section for the default Compose stack, which already runs both Java banks and the ATM. Use only the probes for services you started. A direct debit or conformance test can change the initial balances.

FinSim includes independent in-memory sample banks implementing the `finsim/v1` participant contract in Java (`samples/bank-java`), Python (`samples/bank-python`), Node.js/TypeScript (`samples/bank-node`), and Go (`samples/bank-go`), plus an independent Java ATM terminal (`samples/atm-java`).

### Option A: Java Sample Banks (Bank A & Bank B)

In a new terminal, start **Bank A** on port 9001:

```bash
./gradlew :sample-bank-java:bootRun
```

In another terminal, start **Bank B** on port 9002:

```bash
./gradlew :sample-bank-java:bootRun --args="--spring.profiles.active=bank-b"
```

### Option B: Python (FastAPI) Sample Bank

FinSim also provides a standalone Python participant bank on port 9003:

```bash
cd samples/bank-python
python3 -m venv .venv
source .venv/bin/activate  # On Windows: .venv\Scripts\activate
pip install -r requirements.txt
python app.py              # starts on port 9003
```

### Option C: Node.js / TypeScript Sample Bank

FinSim also provides a standalone Node.js / TypeScript participant bank on port 9012:

```bash
cd samples/bank-node
npm ci
npm run build              # optional: npm start runs this automatically
npm start                  # starts on port 9012
```

On PowerShell, use `$env:PORT=9010; npm start` to override the port.

### Option D: Go Sample Bank

FinSim also provides a standalone Go participant bank on port 9004 using only the Go standard library (`net/http`):

```bash
cd samples/bank-go
go run .                   # starts on port 9004 (or PORT=9010 go run .)
```

### Option E: Java Sample ATM (`atm-01`)

FinSim also provides a standalone synthetic ATM participant (`samples/atm-java`, implementing `/finsim/v1/atm/*`, cassette note inventories, and hardware fault simulation per [ADR 0002](adr/0002-atm-participant-and-partial-dispense.md)) on port 9005:

```bash
./gradlew :sample-atm-java:bootRun
```

### Verify Participant Endpoints

Verify their participant contract endpoints:

```bash
# Health & versioning
curl http://localhost:9001/finsim/v1/institution/health
curl http://localhost:9002/finsim/v1/institution/health
curl http://localhost:9003/finsim/v1/institution/health
curl http://localhost:9012/finsim/v1/institution/health
curl http://localhost:9004/finsim/v1/institution/health
curl http://localhost:9005/finsim/v1/institution/health

# Capabilities
curl http://localhost:9001/finsim/v1/institution/capabilities
curl http://localhost:9003/finsim/v1/institution/capabilities
curl http://localhost:9012/finsim/v1/institution/capabilities
curl http://localhost:9004/finsim/v1/institution/capabilities
curl http://localhost:9005/finsim/v1/institution/capabilities

# Inspect initial synthetic balances & ATM cassettes
curl http://localhost:9001/sample/accounts
curl http://localhost:9002/sample/accounts
curl http://localhost:9005/sample/cassettes
```

Before sending a payment, record each starting balance. The platform and the sample banks can start with different amounts. See [how to reconcile all four samples across a platform reset](known-limitations.md#reconcile-participant-balances-with-the-platform).

You can even test a direct idempotent payment leg against Bank A:

```bash
curl -i -X POST http://localhost:9001/finsim/v1/payments \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: demo-key-0001" \
  -d '{"transactionId":"tx-demo-1","direction":"DEBIT","accountReference":"ACC-1","money":{"amount":"100.00","currency":"USD"},"reference":"DEMO-001","provenance":"SYNTHETIC"}'
```

---

<a id="cli-setup"></a>

## 3. Install the CLI and inspect the registry

Run one setup block from the repository root. These changes last for the current terminal. Leave `FINSIM_URL` unset for the default `http://localhost:8080`. Check the version before proceeding.

**Bash**

```bash
./gradlew :finsim-cli:installDist
export PATH="$PWD/finsim-cli/build/install/finsim/bin:$PATH"
finsim --version
```

**PowerShell**

```powershell
.\gradlew.bat :finsim-cli:installDist
Set-Alias finsim "$PWD\finsim-cli\build\install\finsim\bin\finsim.bat"
finsim --version
```

Continue to [offline replay](#offline-replay) or [local recovery](#local-recovery). Registry commands below require a running API. Guarded deployments may refuse mutations; pass `--admin-token <token>` or set `FINSIM_ADMIN_TOKEN` when an operator token is required ([#280](https://github.com/mhnuk2007/finsim/issues/280) / [#388](https://github.com/mhnuk2007/finsim/pull/388)).

### List Seeded Institutions and Networks

```bash
# View institutions registered in the system
finsim institutions

# View details for a single institution
finsim institutions --id bank-a

# View the seeded sandbox network and its members
finsim networks --id sandbox

# Discover participant directory and routing capabilities
finsim directory --network sandbox
```

### Register and Join a Custom Institution or Network

This optional example assumes the API and your own merchant service run on the host, with the merchant listening on port 9100. For a containerized API, replace `http://localhost:9100` with a URL reachable from the API container. For example, use `http://merchant-x:9100` if you added a `merchant-x` service on the same Compose network. The default stack does not include a merchant. See [registry addresses](registry.md#seed-data) for the sample services.

```bash
# Optional: create a custom multi-currency network (idempotent by id)
finsim networks create --id custom-net --name "Custom Network" --currencies USD,EUR

# Register a custom merchant service
finsim register --id merchant-x --name "Merchant X" --type MERCHANT --base-url http://localhost:9100 \
  --capabilities ACCOUNT_CREDIT

# Check that the registered type is MERCHANT
finsim institutions --id merchant-x

# Join it to the sandbox network
finsim join --network sandbox --institution merchant-x

# Verify updated network membership
finsim networks --id sandbox

# Suspend or reactivate an institution, or remove a network member
finsim institutions status --id merchant-x --status SUSPENDED
finsim institutions status --id merchant-x --status ACTIVE
finsim networks remove-member --network sandbox --institution merchant-x
```

### Validate Participant Compliance

FinSim includes a conformance test engine that checks participant banks against the contract suite, including edge-case probes:

```bash
finsim verify --url http://localhost:9001
```

---

## 4. Transfer Execution & Fault Injection

FinSim allows operators and developers to execute payments, inspect append-only execution traces, inject deterministic faults, and reconcile uncertain outcomes directly from the CLI.

### Transfer Orchestration

Initiate a transfer across institutions in the sandbox network:

```bash
finsim transfer \
  --network sandbox \
  --from bank-a:ACC-1 --to bank-b:ACC-2 \
  --amount 100.00 --currency USD \
  --reference DEMO-001
```

*(Tip: Accounts can be specified using compound notation `--from bank-a:ACC-1` or flags `--from bank-a --from-account ACC-1`. Pass `--idempotency-key <key>` or let FinSim automatically generate a unique UUID. Append `--json` or `-j` for raw machine-readable JSON output.)*

FinSim coordinates the workflow:
1. Validates institution capabilities and network membership.
2. Executes `DEBIT` on Bank A (`http://localhost:9001/finsim/v1/payments`) with a deterministically derived stage idempotency key.
3. Executes `CREDIT` on Bank B (`http://localhost:9002/finsim/v1/payments`).
4. Moves the aggregate state from `CREATED` to `COMPLETED`.

### Inspecting Append-Only Execution Traces

In Bash, enter the ID returned by the successful payment. In PowerShell, replace the first line with `$tx = Read-Host "Transaction ID"`.

```bash
read -r -p "Transaction ID? " tx
finsim trace "$tx"
```

The trace captures:
- Aggregate stage transitions (`CREATED` → `ACCEPTED` → `IN_PROGRESS` → `COMPLETED`).
- Outbound HTTP participant requests, response status codes, and call durations.
- Injected faults and rule evaluations.

### Listing Transfer History

List the first page for the active simulation run, or filter by network,
institution (either side), state, and an explicit historical run:

```bash
finsim transfers
finsim transfers --network sandbox --state UNKNOWN --institution bank-a
finsim transfers --simulation-run-id RUN-001 --limit 25 --offset 25
finsim transfers --network sandbox --json
```

The default page size is 25 and the offset is 0. Limits range from 1 to 100.
Each invocation fetches one page in server order. JSON output includes
`items`, `total`, `limit` and `offset`, with monetary amounts as exact strings.
Omit the run ID to use the active run. Use `finsim trace <transactionId>` to
inspect an individual transfer.

<a id="local-recovery"></a>

### Resolve a lost credit reply on the local stack

Use the CLI from section 3. Start from fresh Java participants for the totals below. Earlier payment and verification exercises change balances. Run `finsim fault list` first and check for competing rules. If another test owns a rule, use a separate sandbox.

```bash
finsim fault add --target bank-b --type TIMEOUT --stage CREDIT --behavior RESPONSE_LOST_AFTER_PROCESSING --times 1
finsim transfer --network sandbox --from bank-a:ACC-1 --to bank-b:ACC-2 --amount 50.00 --currency USD --reference LOST-ACK --idempotency-key LOST-ACK-0001 --json
```

Save the `transactionId` returned with `state: UNKNOWN`. The debit and credit each ran once. The switch still needs confirmation. Set the ID using one of the prompts below.

```bash
read -r -p "Transaction ID? " tx
```

```powershell
$tx = Read-Host "Transaction ID"
```

Run in either shell.

```bash
finsim trace "$tx"
finsim resolve "$tx"
finsim trace "$tx"
curl http://localhost:9001/sample/accounts
curl http://localhost:9002/sample/accounts
```

Expect a timeout, a status lookup confirming the existing credit and `COMPLETED`. ACC-1 at bank-a moves from 1,000 to 950 USD. ACC-2 at bank-b moves from 100 to 150 USD. Resolution adds no second credit. The sample balance route is a Java helper outside the participant contract.

If the transfer remains `UNKNOWN`, check bank health and [the decision table](adr/0001-resolving-unknown-transfers.md). A CLI transfer without `--idempotency-key` generates a new key. Use the original ID to reconcile. The one-use rule expires after matching. If you cancel beforehand, use `finsim fault remove` with the unused rule ID from `finsim fault list`.

Send the same payment again, with its key.

```bash
finsim transfer --network sandbox --from bank-a:ACC-1 --to bank-b:ACC-2 --amount 50.00 --currency USD --reference LOST-ACK --idempotency-key LOST-ACK-0001 --json
curl http://localhost:9001/sample/accounts
curl http://localhost:9002/sample/accounts
```

Expect the `transactionId` of the first payment, `COMPLETED`, and the same 950 and 150 USD. The banks are not called again. While a transfer is `UNKNOWN`, its key is refused with `409 RECONCILIATION_REQUIRED`.

The key belongs to the first payment, so reset the stack before another run. This deletes the local FinSim database and every payment in it. The sample banks return to 1,000 and 100 USD.

```bash
docker compose down --volumes
docker compose up -d --wait
```

To stop the stack and keep the database volume, use `docker compose down`. Restarted sample banks recreate their in-memory state either way.

<a id="offline-replay"></a>

### Declarative Scenario DSL & Deterministic Replay

The offline fixture starts at 500 / 100 USD. Its assertions require `UNKNOWN`, then `COMPLETED` and 450 / 150 USD. Use `--verify-replay` for isolated comparisons. The separate `--live` mode cannot verify balances or replay and rejects `ADVANCE_TIME`. When a `--live` scenario includes required balance assertions and no other assertion fails, the CLI reports `INCOMPLETE` and exits with **`3`** (`EXIT_INCOMPLETE`) rather than `0` — real assertion failures exit **`1`**. In `--json` mode, check `passed` (`false`), `status` (`"INCOMPLETE"`), `incomplete` (`true`), and `skippedBalanceAssertions`.

To run reproducible multi-step chaos workflows declaratively from YAML or JSON (including stage-targeted faults like `RESPONSE_LOST_AFTER_PROCESSING` and virtual-clock `startTime` / `ADVANCE_TIME` time-travel steps) and verify canonical trace + exact `BigDecimal` balance equivalence across isolated runs:

```bash
# Run the built-in lost-credit timeout & ADR 0001 recovery scenario with isolated replay verification
finsim scenario run docs/scenarios/lost-credit-timeout-and-recovery.yaml --verify-replay

# Machine-readable JSON summary (supports --live for single-pass wall-clock execution against a running API server;
# scenarios containing ADVANCE_TIME steps require offline/in-memory mode and are rejected under --live)
finsim scenario run docs/scenarios/lost-credit-timeout-and-recovery.yaml --verify-replay --json
```

See [docs/scenarios/lost-credit-timeout-and-recovery.yaml](scenarios/lost-credit-timeout-and-recovery.yaml) for a complete `finsim/scenario/v1` example and [architecture/virtual-clock.md](architecture/virtual-clock.md) for the deterministic Virtual Clock and Two Clocks architecture.

---

## 5. Connect Your Own Institution

You can implement the `finsim/v1` participant contract in any language:
1. Implement the four endpoints described in [contract-v1.md](contract-v1.md):
   - `GET /finsim/v1/institution/health`
   - `GET /finsim/v1/institution/capabilities`
   - `POST /finsim/v1/payments`
   - `GET /finsim/v1/payments/{transactionId}?leg=...`
2. Register your institution using `finsim register` or `POST /api/v1/institutions`.
3. Add it to a network using `finsim join` or `POST /api/v1/networks/{networkId}/members`.

---

## What's Next

- See [`web/README.md`](../web/README.md) to run the browser Simulation Cockpit (Demo Mode or Live API).
- See [`site/README.md`](../site/README.md) to run or export the Next.js Public Website & Docs Hub.
- See [deployment-oracle-cloud.md](deployment-oracle-cloud.md) for production Docker Compose + Caddy deployment.
- See [architecture/virtual-clock.md](architecture/virtual-clock.md) for the Virtual Clock and Two Clocks deterministic simulation architecture.
- See [registry.md](registry.md) for details on registry APIs and SSRF URL protection.
- See [database.md](database.md) for database schema, Flyway migrations, and Testcontainers setup.
- See [roadmap.md](roadmap.md) for the long-term roadmap beyond Milestone 1.
- See [CONTRIBUTING.md](../CONTRIBUTING.md) to contribute code or sample banks.
