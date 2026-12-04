# Sample ATM Participant (`atm-01`, Java)

Independent synthetic ATM terminal container implementing the capability-gated `/finsim/v1/atm/*` contract (`CASH_DISPENSE`, `STATUS_QUERY`) per ADR 0002.

## Run locally

```bash
./gradlew :sample-atm-java:bootRun
```

Default port: `9005`.

## Contract Endpoints
- `GET /finsim/v1/institution/health`
- `GET /finsim/v1/institution/capabilities` (`institutionType: ATM`, `capabilities: [CASH_DISPENSE, STATUS_QUERY]`)
- `POST /finsim/v1/atm/dispenses` (requires `Idempotency-Key` 8–128 chars)
- `GET /finsim/v1/atm/dispenses/{transactionId}`

## Sample Inspection & Fault Simulation Helpers (non-contract)
- `GET /sample/cassettes` — view physical note counts per denomination and total cash remaining
- `POST /sample/cassettes/reset` — reset cassette stock, dispensed history, and armed hardware faults
- `POST /sample/faults` — arm next dispense hardware behavior (`PARTIAL_JAM`, `PRE_DISPENSE_FAILURE`, `POWER_LOSS_AFTER_PARTIAL`, `CASSETTE_DEPLETED`, `DELAY`, `DUPLICATE_CONFIRM`)
