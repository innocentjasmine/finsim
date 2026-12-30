# FinSim application sandbox architecture

**Proposed architecture · 28 December 2026**
[Reviewed baseline 3204253](https://github.com/mhnuk2007/finsim/tree/32042535619e65a19d8ebbabe943c96d543481c8) · [Product vision](../product-vision.md) · [Domain model](../financial-domain-model.md) · [Glossary](../glossary.md)

## 1. What a developer should be able to prove

A store submits a USD 50 checkout and loses the response. The developer should be able to identify the original attempt, establish whether the customer was charged, fulfil the order once and reproduce the failure in CI. A subsequent USD 15 refund should leave a net movement of USD 35.

Start with one merchant, one currency, synthetic aliases and a private local installation. M3 ends at customer and merchant postings. Institutional clearing and finality remain proposed M6 work. The store owns inventory, tax, order policy and shipping.

Local development and CI must remain free and self-hostable. A developer can run the API, database, sample banks and store locally without a cloud account, paid service, external payment provider or mandatory SDK. No real funds, banking credentials or customer data enter the simulation.

## 2. Three integration levels

```mermaid
flowchart TD
    A[Application developer] --> C[Proposed commerce API]
    F[Fintech developer] --> P[Platform API]
    C --> E[Financial engine]
    P --> E
    E --> L[Ledger and recovery]
    E -->|Participant protocol| B[Sample or custom bank]
    I[Infrastructure developer] -->|Implements| B
```

| Level | Developer task | Entry point |
| --- | --- | --- |
| Application sandbox | Collect a school fee or refund an order. | Proposed merchant HTTP API, later a hosted synthetic checkout. |
| Financial operations | Test a transfer, hold, capture or recovery. | Existing platform operations under `/api/v1`. |
| Financial infrastructure | Replace a sample bank and verify its behaviour under faults. | Implement participant operations under `/finsim/v1`. |

All three use one financial engine. A store can test payment recovery without implementing a bank.

### Start with the existing platform

Build a small Spring Boot store with its own database. First integrate through the [current contract](../../contract/finsim-v1.openapi.yaml). Repeat the same scenarios with a non-JVM HTTP client. Record which recovery, identity and event-handling logic both clients need before approving a merchant API.

| Existing surface | Use in the experiment |
| --- | --- |
| `GET /api/v1/networks/{networkId}/directory` | Check membership and capabilities. Verify participant readiness separately. |
| `POST /api/v1/networks/{networkId}/transfers` | Exercise a direct transfer and a linked return. |
| `POST /api/v1/authorizations` and its capture and void operations | Exercise platform holds and capture recovery. |
| `GET /api/v1/transfers/{transactionId}`, its trace and POST resolve operation | Inspect the original transfer and recover uncertainty. |
| `GET /api/v1/authorizations/{authorizationId}` | Inspect the current hold after recovery. |
| Fault, clock and simulation operations | Let the test harness control the experiment. |

The participant endpoint `/finsim/v1/payments` handles a bank leg. Keep it behind the engine. Preserve the four mandatory participant operations and optional ATM behaviour. Use a test receiver to simulate store notifications until event delivery exists. Label harness evidence separately.

## 3. Proposed boundaries

```mermaid
flowchart TD
    U[Browser] --> S[Store backend]
    S --> D[(Store database)]
    S -->|Commands and reads| C[Commerce API]
    C --> E[Financial engine]
    E --> B[Synthetic participants]
    E --> L[Ledger]
    C --> O[Commerce state and outbox]
    O --> I[Event inbox]
    S -->|Poll| I
    H[Test harness] --> T[Simulation controls]
    T --> E
```

Keep the Spring Modulith modular monolith and PostgreSQL. Defer microservices until a measured operational need justifies separation. The boxes show responsibilities. Group them into modules only where ownership and dependency checks justify it.

| Owner | Durable responsibility |
| --- | --- |
| Store | Order, stable request keys, consumed events, fulfilment decision and shipping work. |
| Provisioning | Merchant profile, permitted destination, funded aliases, allowed network and fixture version. |
| Commerce | Intent, attempt, refund reservation, engine references and transactional outbox. |
| Existing engine | Holds, legs, transfer outcomes, recovery and requests to post financial effects. |
| Ledger | Balanced journals and projections. Commerce never posts a second copy. |
| Delivery | Event availability, delivery attempts and retry history. |
| Reconciliation and disputes | Independent statement matches, discrepancies, contested amounts and linked adjustments. |

Commerce calls public application services. Keep internal repositories private. Simulation already depends on the ledger. Resolve the active run at a permitted boundary and pass the pinned identity inward. Run `ModularityTests` and `ArchitectureRulesTests` before widening dependencies.

## 4. Projects, environments and templates

```mermaid
flowchart TD
    W[Workspace] --> S[School project]
    W --> P[Store project]
    S --> D[Development]
    S --> T[CI]
    P --> L[Local]
    T --> A[Run A]
    T --> B[Run B]
    L --> C[Run C]
```

A workspace groups collaborators. A project identifies an application. An environment holds configuration and isolation policy. A run records one execution. A scenario describes actions and assertions. A snapshot captures supported state.

Begin with one local project and an isolated environment per test job. Use fixture configuration before introducing workspace management. Version each template with its starting state, required capabilities, scenario and expected evidence.

| Template | Resources and test |
| --- | --- |
| Basic checkout, first | Customer, merchant, two banks and a network. Recover a lost reply. |
| School fees, later | Guardian, student and school. Apply a partial payment once. |
| Marketplace, later | Buyer, seller and platform. Preserve the payable after a failed payout. |
| Subscriptions, later | Mandate and schedule. Prevent a second debit for an uncertain occurrence. |
| Institutional settlement, M6 | Institutions and liquidity. Check obligations and finality separately. |

**School example.** A parent pays PKR 4,000 against a PKR 10,000 invoice. If the school loses the receipt, it checks the original payment and allocation. Once applied, PKR 6,000 remains due. The school owns that calculation. Each checkout can still collect its requested amount in full.

### Access and readiness

A local fixture supplies a buyer with USD 100, a merchant with USD 20, two participant accounts, a network and a funded alias. Verify opening positions independently. Fail setup when a required capability or observation is unavailable.

The current local platform has no user accounts or RBAC. Bind the experiment to a private environment. Keep administrative controls, fault injection and reset outside the store. Existing production toggles do not provide merchant isolation.

For a future shared deployment, derive project and merchant from authenticated server credentials. Check ownership on every read, command, trace and event. Resolve the destination from the merchant profile. A run ID or alias grants no access. Keep credentials out of browser code, fixtures and exports. Accept synthetic data only.

## 5. Proposed merchant contract

These illustrative routes under `/api/v1/commerce` require ADR and OpenAPI review. They are unavailable on the reviewed baseline.

| Method | Path | Purpose |
| --- | --- | --- |
| POST | `/payment-intents` | Create or replay an order’s collection objective. |
| GET | `/payment-intents/{id}` | Read current evidence, attempt references, collected and returned amounts. |
| POST | `/payment-intents/{id}/confirm` | Submit a synthetic funding alias. |
| POST | `/payment-intents/{id}/cancel` | Cancel only when safe or release an eligible hold. |
| POST | `/refunds` | Reserve capacity and initiate a linked return. |
| GET | `/refunds/{id}` | Inspect refund evidence. |
| GET | `/events?after={cursor}` | Read scoped events after an opaque cursor. |
| POST | `/payment-intents/{id}/capture` | Later extension for manual capture. |

Example creation with `Idempotency-Key: order-1001-create`.

```json
{
  "orderReference": "ORDER-1001",
  "money": {"amount": "50.00000000", "currency": "USD"},
  "captureMode": "AUTOMATIC"
}
```

Example response before confirmation.

```json
{
  "id": "pi_demo_1001",
  "orderReference": "ORDER-1001",
  "status": "REQUIRES_PAYMENT_METHOD",
  "money": {"amount": "50.00000000", "currency": "USD"},
  "provenance": "SYNTHETIC"
}
```

Start with automatic full collection. Use separate keys for creation, confirmation and each refund. Proposed responses use 201 for creation, 202 for accepted unresolved work, 409 for conflicting reuse or blocked transitions and 400 for invalid input. A successful HTTP exchange alone cannot authorize fulfilment.

### Two checkout experiences

Prioritize backend API checkout in M3. The store determines the amount from its order and sends a synthetic alias on confirmation. Verify the returned order, currency, amount and collection evidence before fulfilment.

Later, a FinSim-hosted page can run on the developer’s own installation. The store creates a short-lived session bound to the intent and an approved return destination. The browser chooses a synthetic instrument. The page uses the same commerce service. On return, the store reads the intent server-side. A closed tab or a forged redirect cannot change the financial decision.

### Replaceable Spring Boot integration

The store defines a port using its own types. The following Java sketch illustrates the boundary.

```java
interface PaymentGateway {
    PaymentView create(CreatePayment command);
    PaymentView confirm(ConfirmPayment command);
    PaymentView inspect(String intentId);
    RefundView refund(RefundPayment command);
}

@Service
final class CheckoutService {
    private final PaymentGateway gateway;

    CheckoutService(PaymentGateway gateway) {
        this.gateway = gateway;
    }

    PaymentView inspect(String intentId) {
        return gateway.inspect(intentId);
    }
}
```

Select a FinSim HTTP adapter through Spring configuration. Keep stable keys in the commands and preserve uncertain outcomes in the views. A production integration belongs to the store and needs separate credentials and provider-specific tests for retries, cancellation and refunds. Never switch providers to retry an unresolved payment.

Publish optional SDKs only after the HTTP contract stabilizes. Run the same conformance scenarios through plain HTTP and each SDK.

## 6. Recovery across commits

```mermaid
sequenceDiagram
    participant S as Store
    participant C as Commerce
    participant E as Engine
    participant B as Bank
    S->>S: Persist order and request keys
    S->>C: Confirm intent
    C->>C: Commit attempt and engine key
    C->>E: Dispatch original command
    E->>B: Execute leg
    B--xE: Reply lost
    E-->>C: Outcome uncertain
    C-->>S: Processing
    C->>E: Resolve original transfer
    E->>B: Query original leg
    B-->>E: Confirm outcome
    E-->>C: Current evidence
    C->>C: Commit collection and event
    S->>C: Read current intent
    C-->>S: Full collection confirmed
    S->>S: Commit fulfilment decision once
```

The transactional outbox is the preferred design, subject to an ADR. Its atomic boundary covers commerce state and event creation. The engine and store commit independently.

1. Scope command identity by project where applicable, merchant, original run, command kind and key. Compare a canonical payload fingerprint. Replay the same request or reject a changed payload. Enforce one collection per order independently of request keys.
2. In a short transaction reserve one active attempt, pin the run and persist the exact downstream command identity. Commit before remote work. Concurrent confirmations must converge on that attempt or conflict.
3. If the caller loses the transaction ID, prove that exact replay of the persisted engine command recovers the original reference across restart. Test the interval before a replay response exists. If replay cannot establish identity, block automatic redispatch and design a durable lookup before enabling it. Never infer identity from an amount, balance or transfer list.
4. Resolve an uncertain capture through the original transfer. The original key can keep returning an old response. Read current transfer and authorization evidence. Keep the hold protected while uncertain. A rejection permits replacement only after outstanding effects are cleared.
5. After a confirmed full collection, commit commerce state and one outbox event together. If the engine committed first and commerce crashed, a repair worker rereads the engine and applies the missing transition once. Keep partial captures under review.
6. Align with the detailed design (`docs/design/m3-application-sandbox.md` §8): in one transaction, the store commits durable inbox receipts (marked as independently discoverable pending work) and advances its checkpoint. An order worker separately processes pending receipts, inspects payment evidence outside the store transaction, and commits the order-level fulfilment decision and shipping job together before marking the receipt processed. On restart after a receipt/cursor commit with **no redelivery**, recovery discovers the pending receipt without rewinding the cursor; verify `1` receipt, `1` fulfilment decision, and `1` shipping job, then redeliver the same event and verify all three counts remain unchanged. If shipping acknowledgement is lost, query the provider or reuse its supported idempotency mechanism before dispatching again.

## 7. Notifications, refunds and disputes

Start with a pull inbox. Give each event a stable ID, resource ID, version and scope. A delivery has a separate ID. Ignore duplicate effects and reread current state on gaps or stale events. Define cursor retention and resynchronization before allowing expiry. A browser redirect supplies no financial evidence.

Add callbacks later through a controlled receiver. Restrict outbound destinations, authenticate deliveries, rotate credentials and check freshness with wall time. Bound retries and expose failed deliveries for inspection. Delivery failure leaves the financial result intact.

A refund references one confirmed collection. Reserve remaining capacity atomically before dispatch. Count completed, pending and unresolved returns once each. Protect disputed amounts from overlapping returns. Release capacity only after definitive failure or safe cancellation. Preserve original postings and request linked adjustments through the engine.

Match statements by independent references, amount and currency. Reimport must have no financial effect. Surface missing, ambiguous and duplicate rows. A dispute links the original evidence, contested amount, decision and any adjustment.

## 8. Isolation, reset and replay

Use a separate Compose project, volumes, ports and participants per CI job. Capture fixture version, seed, clock changes, faults, causal order and observed outcomes. Compare normalized financial effects and transitions. Exclude credentials and generated wall-clock values.

Authorization expiry uses virtual time. Current snapshot creation rejects unsettled captures. Platform restore cannot rewind independent banks or the store. Recreate all fixtures for repeatable end-to-end tests.

Before enabling commerce snapshots, define which intent, attempt, key and event records move together. Initially block unsafe lifecycle changes during unresolved work. Quarantine old deliveries and invalidate old cursors across runs. Pause dispatch during `FAILED_RESTORE` and follow the documented recovery procedure.

Shared hosting requires project isolation across data, clocks, faults, snapshots, participants, event queues and exports. Require quotas, retention policies and recovery drills first.

## 9. Worked checkout and acceptance tests

Run two independent cases from fresh fixtures, with no fees or unrelated activity. The numbers below are platform balances in USD.

| Step | Customer settled | Reserved | Available | Merchant settled |
| --- | ---: | ---: | ---: | ---: |
| Opening | 100 | 0 | 100 | 20 |
| Hold 50 | 100 | 50 | 50 | 20 |
| A only, capture uncertain before posting | 100 | 50 | 50 | 20 |
| Capture posted | 50 | 0 | 50 | 70 |
| Repeated notification | 50 | 0 | 50 | 70 |
| Refund 15 posted | 65 | 0 | 65 | 55 |

**A. Lost bank reply.** The bank may already have changed its balance. Resolve the original leg and confirm one capture journal. Keep fulfilment pending until the records agree.

**B. Lost store notification.** The engine has posted the payment. The store reads the confirmed result and later receives the event twice. Verify one fulfilment using the store’s records.

In both cases, verify one collection and one refund. Compare each account with its own opening position. The customer moves −35 and the merchant +35. These postings establish no interbank finality.

### Failure matrix

| Injected condition | Evidence required |
| --- | --- |
| Creation reply lost or two keys confirm the same order | One intent and at most one successful collection. |
| Bank applies a leg and loses the reply | Preserve uncertainty, recover the original leg and verify one capture journal. |
| Crash before transaction ID reaches commerce | Recover the same reference or remain blocked without a second debit. |
| Engine commits before commerce stops | Repair one collection and one logical event. |
| Store misses notification and receives it twice | Retrieve current state and prove one fulfilment from store records. |
| USD 15 returned from USD 50 | Customer closes at 65 and merchant at 55. Competing refunds of 25 and 20 cannot both reserve the remaining 35. |
| Reset, restore or stale event | No old delivery changes a new run. |
| Required evidence unavailable | Report incomplete verification with the missing observation. |

## 10. Delivery order and remaining decisions

First run the store and HTTP client against existing APIs. Next prove crash recovery and review the smallest merchant contract. Then implement checkout and the inbox, followed by refunds, reconciliation, disputes and replay. Keep hosted callbacks and shared tenancy separate.

Use a store-owned payment adapter for create, confirm, inspect and refund. Document provider-specific recovery and cancellation behaviour. Switching adapters requires conformance tests for each provider. FinSim never forwards synthetic requests to a real bank.

### Questions for the implementation ADRs

- What durable engine identity can be recovered before any transaction ID returns?
- How long must order references, command keys and event cursors remain recoverable?
- Which reset and restore conditions should block the operator, and which require a new isolated fixture?
- When do disputed amounts become eligible for refund again?

[API catalogue](../api-catalogue.md) · [Authorizations](authorizations.md) · [Simulation lifecycle](simulation-lifecycle.md) · [Security](../../SECURITY.md) · [ADR process](../../CONTRIBUTING.md#when-you-need-an-adr) · [Roadmap](../roadmap.md)
