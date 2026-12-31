# ADR 0009: Optional account inquiry capability

- **Status:** Accepted
- **Date:** 2026-12-22
- **Accepted:** 2026-12-31
- **Deciders:** @mhnuk2007, @innocentjasmine
- **Comment period ends:** 2026-12-30

## Context

A verifier can replay a payment and compare replies, but identical replies alone cannot show whether a bank applied the debit twice. The Java sample exposes a demo-only `GET /sample/accounts`. The other sample banks lack a common balance read, and [ScenarioHttpAdapter](../../finsim-api/src/main/java/io/github/mhnuk2007/finsim/scenario/ScenarioHttpAdapter.java) calculates expected balances from YAML fixtures.

[Issue #171](https://github.com/mhnuk2007/finsim/issues/171) asks for an independent observation of the participant's balance while keeping a four-route bank fully conformant. [ADR 0006](0006-ledger-read-api.md) and [#172](https://github.com/mhnuk2007/finsim/issues/172) cover FinSim's own ledger. A participant can apply a leg and lose its reply before FinSim records the outcome. The two views can legitimately differ.

## Decision

### Discover support before reading

Add one optional participant operation, `GET /finsim/v1/accounts/{accountReference}/balance`. Keep the four mandatory operations unchanged.

| Method | Path |
| --- | --- |
| GET | `/finsim/v1/institution/health` |
| GET | `/finsim/v1/institution/capabilities` |
| POST | `/finsim/v1/payments` |
| GET | `/finsim/v1/payments/{transactionId}` |

A direct client may call the operation only when a successful capabilities response includes `ACCOUNT_INQUIRY`. Registry-routed callers must also respect the institution's registered capabilities and existing routing restrictions. Never probe an undeclared route or fall back to a sample-specific endpoint. Report discovery failures and failures of advertised operations explicitly.

Inquiry is read-only and requires no `Idempotency-Key`. Read one committed balance without creating an account, posting an entry, reserving funds or changing payment state. A balance cannot identify which transaction moved funds. Continue to resolve `UNKNOWN` through leg status, never through inquiry.

### Select one balance

The participant URL identifies the institution. Treat the decoded `accountReference` as an opaque, non-blank identifier of at most 64 characters. Validate the request before looking up the account. A supplied `currency` must occur once and match `^[A-Z]{3}$` exactly. Do not trim or uppercase it. Select the requested currency's balance or, when `currency` is omitted, the account's sole balance.

| Request or lookup result | HTTP response |
| --- | --- |
| Invalid reference, or blank, repeated or malformed currency (including `?currency=`, `usd` and `US`) | `400 INVALID_REQUEST` |
| Unknown account, no balance, or no balance in the requested well-formed currency | `404 ACCOUNT_NOT_FOUND` |
| Currency omitted and the account has several currencies | `400 INVALID_REQUEST` with a message asking for `currency` |
| The selected balance is unexpectedly negative | `500 INTERNAL_ERROR` without returning a balance or clamping it to zero |
| The selected balance is zero or positive | `200 OK` with that balance |

For `GET /finsim/v1/accounts/ACC-1/balance?currency=USD`, a successful response has three required fields.

```json
{
  "accountReference": "ACC-1",
  "money": { "amount": "500.00000000", "currency": "USD" },
  "provenance": "SYNTHETIC"
}
```

Define an `AccountBalance` response that echoes the account reference and returns the selected currency. Reuse `Money` and `Provenance` in the [OpenAPI contract](../../contract/finsim-v1.openapi.yaml). Serialize the non-negative settled amount as an exact decimal string with eight fractional digits, including `"0.00000000"` for zero. This output fits the existing `Money.amount` pattern. Constrain the response amount to `^\d+\.\d{8}$` without changing payment input precision. Participants that need signed balances cannot advertise this version of inquiry.

All three errors use the existing `Error` schema with required `code` and `message`. For example, a valid request for a missing USD balance returns HTTP 404.

```json
{
  "code": "ACCOUNT_NOT_FOUND",
  "message": "No USD balance exists for this account."
}
```

Add `ACCOUNT_NOT_FOUND` to `ApiErrorCode` and the contract's `Error.code` examples, reusing the existing `INTERNAL_ERROR` code. Keep `AC01` as a payment rejection reason. Inquiry never returns a rejected payment leg.

### Interpret the observation

`money.amount` is the participant's current book balance after completed postings, before subtracting outstanding holds. It corresponds to the meaning of `settledBalance` in ADR 0006. For example, a settled balance of 500 USD with 20 USD reserved still reports 500 USD here. The ledger can separately show 480 USD available and maintains `availableBalance + reservedBalance = settledBalance`.

FinSim's `GET /api/v1/ledger/balances` remains a run-scoped collection with signed projections and a successful empty result when nothing matches. Inquiry selects one participant-owned balance, has no `simulationRunId` and cannot read historical runs. [ADR 0005](0005-simulation-snapshot-reset-restore.md) leaves external bank state outside reset and restore. Discard old observations when the run changes.

### Roll out after approval

1. **Contract and registry.** Add `ACCOUNT_INQUIRY` once to `components.schemas.Capability` and to [Capability.java](../../finsim-registry/src/main/java/io/github/mhnuk2007/finsim/registry/Capability.java). All four capability arrays already use `$ref: "#/components/schemas/Capability"` for their items on `main`. Preserve that reference in `Capabilities.capabilities`, `Institution.capabilities`, `RegisterInstitutionRequest.capabilities` and `ParticipantDirectoryEntry.capabilities` to prevent inline enums from drifting apart. Mark the route optional in OpenAPI and the [API catalogue](../api-catalogue.md).
2. **Persistence.** Use the next available version in the global Flyway sequence at implementation time (currently **V18+** after [V17](../../finsim-api/src/main/resources/db/migration/V17__fault_rule_registration_order.sql)). [V2](../../finsim-registry/src/main/resources/db/migration/V2__registry.sql) created an unnamed check on `registry_institution_capabilities.capability`. [V8](../../finsim-api/src/main/resources/db/migration/V8__add_atm_withdrawals_and_registry_expansion.sql) replaced it with `chk_registry_institution_capabilities_capability`. In one migration, drop that check and the legacy `registry_institution_capabilities_capability_check` with `IF EXISTS`, then recreate the named check allowing exactly `ACCOUNT_DEBIT`, `ACCOUNT_CREDIT`, `STATUS_QUERY`, `CASH_DISPENSE` and `ACCOUNT_INQUIRY`. Leave applied migrations and existing registrations unchanged.
3. **Banks and Cockpit.** Implement and advertise inquiry together in `samples/bank-java`, `bank-python`, `bank-node` and `bank-go`. Retain Java's demo helper for compatibility. Update the [Web capability type](../../web/src/api/types.ts) and [NetworkView](../../web/src/features/network/NetworkView.tsx). Separate selectable capabilities from registration defaults so new banks do not silently opt in.
4. **Scenario DSL.** Keep fixture accounting and offline runs deterministic. With HTTP cross-checking enabled and support declared, sample the same institution, account and currency before and after a completed step. Compare exact deltas against the fixture model in an isolated run. Report mismatches or read failures as assertion failures. Preserve the local model and payment outcome. Defer comparison while a leg is unresolved.

### Make verifier results explicit

[ParticipantVerifier](../../finsim-cli/src/main/java/io/github/mhnuk2007/finsim/cli/ParticipantVerifier.java) currently requires every phase to return `PASS`. Add a ninth phase for inquiry to the text and JSON reports for `finsim verify --url`. Require every mandatory phase to pass. Accept `SKIP` only for inquiry following valid discovery without `ACCOUNT_INQUIRY`. A blanket allowance for skipped phases would hide missing prerequisites.

| Discovery | Inquiry phase | Overall result if mandatory phases pass |
| --- | --- | --- |
| Valid, capability absent | `SKIP` with reason, zero inquiry calls | Pass |
| Valid, advertised and all assertions pass | `PASS` | Pass |
| Advertised but unreachable, missing route, invalid response or wrong delta | `FAIL` | Fail |

Failed or malformed discovery fails the mandatory capabilities phase. Do not issue balance requests in that case.

For an advertising bank, read seeded `ACC-1` and `ACC-2` in USD before the existing execution phase. Check identity, currency, decimal representation and synthetic provenance on each read. After the existing 1.00 USD debit, require the `ACC-1` balance to decrease by exactly 1.00. After the existing 1.00 USD credit, require `ACC-2` to increase by exactly 1.00. Replay, key conflict and business rejection must leave both balances unchanged. Reuse those payments so the verifier still applies only two effects. Check both status and error body for `ACC-UNKNOWN` (404) and `?currency=usd` (400).

## Alternatives considered

| Option | Why rejected |
| --- | --- |
| Require a fifth route or probe every bank | Breaks existing four-route implementations or makes an unsupported route indistinguishable from a missing account. |
| Read the platform ledger or the fixture map alone | Neither independently observes duplicate effects at the participant. |
| Pick the first currency or sum balances | The answer would depend on iteration order or combine different units without an exchange rate. |
| Expose the Java sample's entire account map | Couples clients to a demo and returns unrelated accounts. |

## Consequences

Contributors can opt in without changing the mandatory payment contract. Exact delta checks need isolated fixtures because unrelated writes can change a balance between reads. Clients with exhaustive capability enums need an update before new banks advertise support. Existing payment, idempotency, recovery and ledger invariants remain unchanged.

## Verification

After approval, verify the implementation with the following checks.

- Run Spectral and contract tests for the four unchanged operations, shared capability references, required fields and error examples. Run `ErrorCodeContractTest` and the documentation checks.
- Use PostgreSQL Testcontainers to test a clean install and an upgrade from a populated V17 database. If intervening migrations land, also test upgrading from the version immediately preceding the inquiry migration. Verify that existing bank and ATM registrations retain their exact capability sets without automatic opt-in. Round-trip an explicit `ACCOUNT_INQUIRY` registration and reject unknown capabilities.
- Run bank unit tests and [scripts/conformance.sh](../../scripts/conformance.sh) for Java, Python, Node and Go. Cover zero, single and multiple currencies, malformed input before lookup, missing accounts and currency balances, and repeated reads without effects. In bank unit tests, inject a negative balance and assert `500 INTERNAL_ERROR` with an `Error` body and no `money` field.
- Extend `ParticipantVerifierTest` to assert phase status, exit result, request counts and exact balance deltas. Include an old four-route bank, failed discovery, a broken advertised route and a duplicate debit despite identical replay replies.
- Test scenario checks disabled, unsupported, successful and mismatched, including a fresh baseline after reset. Test Cockpit registration defaults and explicit selection of inquiry.
