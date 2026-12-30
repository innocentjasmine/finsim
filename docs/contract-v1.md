# The `finsim/v1` contract

> **Participant contract and current platform operations.** The machine-readable OpenAPI 3.1 spec is [`contract/finsim-v1.openapi.yaml`](../contract/finsim-v1.openapi.yaml) (Spectral-linted in CI, with full transfer and fault `400`/`404`/`409` error response schemas completed in [#182](https://github.com/mhnuk2007/finsim/pull/182)). If this page and the spec disagree, the spec wins. Changes to the contract require an ADR (see [CONTRIBUTING.md](../CONTRIBUTING.md)). For the full cross-milestone index distinguishing implemented endpoints from proposed and planned M2/M3 routes, see [docs/api-catalogue.md](api-catalogue.md).

See the [API catalogue](api-catalogue.md) for the implemented registry routes.

## The idea

An **institution** is any service you build (a bank, merchant, or gateway) in any language. To join a FinSim network it implements a small HTTP/JSON API, the **participant contract**. FinSim calls that API to move money legs, and exposes its own **network API** for developers and the CLI.

```
developer / CLI ──► FinSim network API ──► participant contract ──► your institution
                        (orchestrates, records, injects faults)
```

FinSim never reads or writes your database. It only knows what your institution tells it through the contract.

## Participant contract (you implement)

| Endpoint | Purpose |
|---|---|
| `GET /finsim/v1/institution/health` | Liveness and supported contract versions |
| `GET /finsim/v1/institution/capabilities` | What you support (`ACCOUNT_DEBIT`, `ACCOUNT_CREDIT`, `STATUS_QUERY`, `CASH_DISPENSE`) and currencies |
| `POST /finsim/v1/payments` | Apply one leg, `DEBIT` or `CREDIT`, of a transfer |
| `GET /finsim/v1/payments/{transactionId}?leg=...` | Report the status of a leg (used to resolve `UNKNOWN`) |
| `POST /finsim/v1/atm/dispenses` | *(Capability-gated: `CASH_DISPENSE`)* Physically dispense cash at an ATM participant ([ADR 0002](adr/0002-atm-participant-and-partial-dispense.md)) |
| `GET /finsim/v1/atm/dispenses/{transactionId}` | *(Capability-gated: `CASH_DISPENSE` + `STATUS_QUERY`)* Report physical dispense hardware state and amounts |

## Network API (FinSim implements)

| Endpoint | Purpose |
|---|---|
| `POST /api/v1/networks/{networkId}/transfers` | Start a transfer |
| `POST /api/v1/networks/{networkId}/atm/withdrawals` | Start an ATM withdrawal (`DEBIT` + `CASH_DISPENSE` + compensating `CREDIT`) |
| `GET /api/v1/atm/withdrawals/{transactionId}` | Inspect ATM hardware state, dispensed/unfulfilled amounts, and adjustment link |
| `POST /api/v1/atm/withdrawals/{transactionId}/confirmations` | Deliver an ATM dispense confirmation notification (detects conflicts with `409 ATM_CONFLICTING_OUTCOME`) |
| `GET /api/v1/transfers` | Paginated transfer history for the active or specified simulation run with network, state, and institution filters ([ADR 0008](adr/0008-paginated-transfer-history-api.md)) |
| `GET /api/v1/transfers/{transactionId}` | State and stage history |
| `GET /api/v1/transfers/{transactionId}/trace` | Recorded stages, calls and faults ([trace limitations](known-limitations.md)) |
| `POST /api/v1/transfers/{transactionId}/resolve` | Resolve an `UNKNOWN` transfer (supports both bank transfers per [ADR 0001](adr/0001-resolving-unknown-transfers.md) and ATM withdrawals per [ADR 0002](adr/0002-atm-participant-and-partial-dispense.md)) |
| `POST/GET/DELETE /api/v1/faults`, `DELETE /api/v1/faults/{faultId}` | Manage or atomically clear fault rules (`403 ADMIN_DISABLED` on mutating calls when disabled in `prod`) |
| `POST /api/v1/institutions` | Register an institution (see [docs/registry.md](registry.md); `403 ADMIN_DISABLED` when disabled in `prod`) |
| `GET /api/v1/institutions` | List registered institutions |
| `GET /api/v1/institutions/{id}` | Inspect an institution |
| `PATCH /api/v1/institutions/{id}` | Suspend or reactivate an institution (`403 ADMIN_DISABLED` when disabled in `prod`) |
| `POST /api/v1/networks` | Create a custom network (idempotent by `id`: `201` created, `200` matching replay, `409 NETWORK_ALREADY_EXISTS` on conflict; `403 ADMIN_DISABLED` when disabled in `prod`) |
| `GET /api/v1/networks` | List networks |
| `GET /api/v1/networks/{networkId}` | Inspect a network and its member institutions |
| `GET /api/v1/networks/{networkId}/directory` | Dynamic participant directory discovery (active members, base URLs, declared capabilities) |
| `POST /api/v1/networks/{networkId}/members` | Join an institution to a network (`403 ADMIN_DISABLED` when disabled in `prod`) |
| `DELETE /api/v1/networks/{networkId}/members/{institutionId}` | Remove an institution from a network (`403 ADMIN_DISABLED` when disabled in `prod`) |
| `GET /api/v1/clock` | Inspect virtual clock state (`virtualNow`, `baseline`, `pendingEvents`, `controlEnabled`) |
| `POST /api/v1/clock/advance` | Deterministically advance virtual business time (`advanceBy` XOR `advanceTo`; `403 SIMULATION_CONTROL_DISABLED` when disabled in `prod`) |
| `GET /api/v1/simulations/status` | Inspect the active run, boot ID and control settings |
| `POST /api/v1/simulations/snapshots` | Capture a named platform snapshot |
| `POST /api/v1/simulations/snapshots/{snapshotId}/restore` | Restore into a new run during the same JVM boot |
| `POST /api/v1/simulations/reset` | Start a new baseline run without resetting external banks |
| `POST /api/v1/authorizations` | Reserve funds in the platform ledger |
| `GET /api/v1/authorizations/{authorizationId}` | Inspect the current hold and linked captures |
| `POST /api/v1/authorizations/{authorizationId}/capture` | Settle part or all of a hold |
| `POST /api/v1/authorizations/{authorizationId}/void` | Release the remaining hold |

[Simulation controls](architecture/simulation-lifecycle.md) can be disabled on hosted servers. [Card holds](architecture/authorizations.md) are managed by the platform. Refunds use a separate transfer referencing a capture. For optional participant extensions and proposed routes see the [catalogue](api-catalogue.md).

## Overlapping fault rules

FinSim evaluates active rules in registration order. **The first rule that triggers wins.** A more specific stage never jumps the queue. For example, register a one-use delay for all stages on `bank-a`, then a timeout for `DEBIT_SOURCE` on the same bank. With probability 1, the first debit is delayed and the next debit times out.

- Match the institution ID case-insensitively. Targets are literal, so `*` cannot match every bank.
- An omitted stage matches all stages. A call without a stage can match only an unrestricted rule. Stage names are case-insensitive. `DEBIT` includes `DEBIT_SOURCE`, `CREDIT` includes `CREDIT_DESTINATION`, `RESOLVE_CREDIT` and `COMPENSATE_UNFULFILLED`, and `REVERSAL` includes `RESOLVE_REVERSAL`. Concrete stages match only themselves.
- Skip exhausted and nonmatching rules. Probabilities 0 and 1 require no random draw. Each eligible intermediate probability consumes one draw from that rule's stream. A miss continues to the next rule. Only the winner consumes one finite `times` count. Later rules keep their counts and random positions.
- `GET /api/v1/faults` lists active rules in evaluation order. Each POST appends a new rule with a server-generated ID. Delete and re-register to replace a rule at the end. Concurrent registrations follow database sequence allocation, with ascending rule ID breaking ties. Equal creation timestamps do not override this order.
- A [snapshot restore](architecture/simulation-lifecycle.md#fault-generator-replay) replaces the entire set in saved order, retaining rule IDs, remaining counts and captured random positions. Java scenarios use declaration order. Browser Demo Mode follows the same first-trigger policy for shared stages. Compare effects across engines with deterministic probabilities. Seeded random samples are reproducible within each engine only.

## Request and response rules

1. **Idempotency.** Use an `Idempotency-Key` of 8–128 characters on payment legs and transfer creation. Identical transfer replay in the active run returns `200` except while `UNKNOWN` or stale `IN_PROGRESS`, where it returns `409 RECONCILIATION_REQUIRED`. A different payload returns `409 IDEMPOTENCY_CONFLICT`. Inspect the returned state on every replay. A missing key returns `400`. Registry operations use natural keys. Check each operation in OpenAPI.
2. **`transactionId` is not a credential.** It identifies a transfer; it never authorizes anything.
3. **Money is a decimal string plus a currency** (`"100.00"`, `"USD"`), never a floating-point number.
4. **Participants report only what they know.** A leg status is `ACCEPTED`, `COMPLETED`, or `REJECTED`. A participant never reports `UNKNOWN`.
5. **`UNKNOWN` belongs to FinSim.** When a call to a participant times out, FinSim marks the transfer `UNKNOWN` (pending reconciliation). It then blocks retries (`409 RECONCILIATION_REQUIRED`) until `resolve` has asked each institution what actually happened. The same block applies to a stale `IN_PROGRESS` transfer, one still in progress past `finsim.transfer.stale-in-progress-after` (default `PT30S`): a matching replay returns `409 RECONCILIATION_REQUIRED`, and `resolve` claims the stale attempt for reconciliation. Calling `resolve` on a fresh `IN_PROGRESS` transfer is too early and returns `409`; if the transfer already reached a terminal state, `resolve` returns that existing result. Always inspect the returned state.
6. **Rejection reason codes vs. API error codes.** A transfer rejected during orchestration is not an HTTP error: it is returned as a `Transfer` with `state: REJECTED` and a domain `reasonCode` (using ISO 20022 reason codes like `AC04`, `AM04`, `DUPL`, or FinSim platform codes like `FINSIM_TIMEOUT`), with `emittedBy` specifying `FINSIM`, `SOURCE`, or `DESTINATION`. Conversely, HTTP 4xx/5xx responses return the `Error` schema with machine-readable API error codes (`INVALID_REQUEST`, `MISSING_IDEMPOTENCY_KEY`, `IDEMPOTENCY_CONFLICT`, `RECONCILIATION_REQUIRED`, `TRANSFER_NOT_RESOLVABLE`, `NOT_FOUND`, `NETWORK_NOT_FOUND`, `NETWORK_ALREADY_EXISTS`, `INVALID_INSTITUTION`, `INSTITUTION_NOT_FOUND`, `INSTITUTION_ALREADY_EXISTS`, `NOT_A_MEMBER`, `INSTITUTION_SUSPENDED`, `ADMIN_DISABLED`, `CAPABILITY_NOT_SUPPORTED`, `SIMULATION_CONTROL_DISABLED`). `ADMIN_DISABLED` (403) is returned by guarded administrative routes in hosted `prod` deployments when no valid admin bearer token is sent (see [SECURITY.md](../SECURITY.md)). `CAPABILITY_NOT_SUPPORTED` is also a transfer `reasonCode`: as an HTTP error it comes from the registry (422); as a `reasonCode` it is a rejection, not an HTTP error.
7. **Everything is `SYNTHETIC`.** Supply `"provenance": "SYNTHETIC"` on participant payment legs and their results. A platform `TransferRequest` instead takes `from`, `to`, `money` and `reference`.

## Transfer states

```
CREATED → ACCEPTED → IN_PROGRESS → COMPLETED   (terminal)
                                 → REJECTED    (terminal, reason code required)
                                 → UNKNOWN     (not terminal; resolves to COMPLETED or REJECTED)
```

## Example: a transfer where the destination times out

1. `POST /api/v1/networks/sandbox/transfers` with `Idempotency-Key: demo-transfer-001`.
2. FinSim sends `DEBIT` to `bank-a`; it answers `COMPLETED`.
3. FinSim sends `CREDIT` to `bank-b`; the call times out (a fault rule, or a real outage).
4. The transfer becomes `UNKNOWN` with `pendingAction: RETRY_CREDIT`. Retrying returns `409 RECONCILIATION_REQUIRED`.
5. `POST /api/v1/transfers/{transactionId}/resolve` queries `bank-a` for the debit. Once the debit is confirmed, it queries `bank-b` for the credit.
   - If it already applied the credit, the transfer becomes `COMPLETED`.
   - If it reports `404 LEG_NOT_FOUND` with a nonblank error message, FinSim re-sends the same `CREDIT` with the same `Idempotency-Key` once, then re-evaluates.
   - If it definitively rejected the credit, FinSim reverses the debit with a new `CREDIT` leg to `bank-a` (`transactionId` `<id>-rev`, `reversalOf` set). The transfer becomes `REJECTED` once the reversal completes.
   - If `bank-b` cannot be reached, the transfer stays `UNKNOWN`; call `resolve` again later.

FinSim checks the transaction ID, direction and `SYNTHETIC` provenance on payment results from both POST and GET. An empty or malformed reply, a mismatched leg, or a 404 without the expected error body leaves the transfer `UNKNOWN`. Resolution stops without sending another debit, credit or reversal.

For a lost debit reply, use the same order. If the source reports `404 LEG_NOT_FOUND`, stop before making a credit. If it confirms the debit and the destination reports a missing credit, send the credit with `<transactionId>-credit`. Compare the [four recovery cases](quickstart.md#recovery-cases) with [ADR 0001](adr/0001-resolving-unknown-transfers.md).

### Pending reversals

When `pendingAction` is `REVERSE_DEBIT`, resolution queries the **source** at `GET /finsim/v1/payments/{transactionId}-rev?leg=CREDIT`. It does not resume the destination credit. The reversal references the original transfer through `reversalOf`.

- `COMPLETED` confirms the refund. The original transfer becomes `REJECTED` without another refund.
- `404 LEG_NOT_FOUND` permits retrying the reversal with its original `<transactionId>-rev` key.
- `ACCEPTED` or an unavailable status leaves the transfer `UNKNOWN`.
- `REJECTED` leaves the transfer `UNKNOWN` with `needsManualReview: true`. Retain the rejection so later status queries return the same result. A rejected reversal is distinct from a missing one.

## Versioning

`finsim/v1` is versioned independently from the platform. Until `1.0`, breaking changes are allowed but need an ADR and a changelog entry. After `1.0`, a deprecation policy with an overlap period for the previous version applies.
