# FinSim financial domain model

**Conceptual model · 28 December 2026**
Baseline: [main at 3204253](https://github.com/mhnuk2007/finsim/tree/32042535619e65a19d8ebbabe943c96d543481c8).

After a payment times out, a developer needs to know whether money moved, which evidence to trust and what the application can safely do next.

FinSim uses synthetic data throughout. Section 3 describes the existing engine. The wider model proposes concepts and test cases. It leaves Java packages, tables and API contracts to subsequent design decisions.

## 1. Parties and financial obligations

A **party** is an individual or organization. Roles depend on the relationship. A school collects tuition as a biller, pays salaries as an employer and pays an electricity bill as a customer.

A **financial obligation** records who owes whom, how much, in which currency and under what conditions. A **payment** addresses an obligation. A **transfer** moves value. A **transaction** identifies an operation in a particular context. An inquiry can produce evidence without moving money.

```mermaid
flowchart TD
    S[School] -->|Creditor| T[Tuition invoice]
    G[Guardian] -->|Debtor| T
    P[Parent] -->|Payer| A[Payment]
    A -->|Applied to| T
    T -->|Benefits| B[Student]
    S -->|Debtor| W[Salary payable]
    W -->|Owed to| E[Employee]
```

One party can fill several roles. The person paying may differ from the debtor or beneficiary. A party reference alone grants no authority to debit an account.

An obligation carries a source reference, debtor, creditor, original amount, currency and any due date. Track adjustments and confirmed allocations separately. The application or biller owns the business record. Checkout can use its reference without copying the entire invoice.

**School fee example.** A guardian owes PKR 10,000. A parent pays PKR 4,000. Once the school applies that payment, PKR 6,000 remains due. If the receipt is lost, query the original allocation before collecting again. A refund changes the payment history. The school decides whether to reopen the debt. Partial invoice payments belong to future billing scenarios.

## 2. Payment dimensions

| Dimension | School fee | Online store |
| --- | --- | --- |
| Business purpose | Tuition | Purchase |
| Funding source | Deposit account | Deposit account |
| Instrument | Account transfer instruction | Debit card |
| Initiation | Scan a QR code | Confirm checkout |
| Channel | Banking app | Website |
| Rail | Account transfer network | Card network |
| Collection model | One-time payment | Authorize, then capture |
| Institutional settlement | Defined by network rules | Defined by scheme rules |

Keep these dimensions separate. A QR code can identify a request. It says little about the funding account or settlement method. Validate each combination against network membership, participant capabilities and the scenario. A stored-value wallet and a wallet holding card credentials can use different funding sources.

## 3. Existing financial engine

| Concept | Rule |
| --- | --- |
| Institution and network | Membership connects them. Capability describes supported operations. Roles such as issuer vary by transaction. |
| Account and balance | Preserve the institution and account reference, including leading zeros. Add currency and simulation run to identify a platform balance. |
| Transfer and leg | A transaction ID identifies a transfer. Several calls can represent one logical participant leg. Preserve leg identity during recovery. |
| Authorization | A hold reserves funds. Captures link to transfers. Void and expiry release unused amounts under the hold rules. |
| Journal | An entry groups balanced postings. Corrections add linked entries and preserve history. |
| Simulation run | Scopes execution and evidence. Reset or restore can change the active run without rewinding independent participants. |

Transfer states are `CREATED`, `ACCEPTED`, `IN_PROGRESS`, `COMPLETED`, `REJECTED` and `UNKNOWN`. A timeout alone cannot establish rejection.

For an uncertain capture, resolve the original transfer through `POST /api/v1/transfers/{transactionId}/resolve`. Replaying the capture key can still return the original response. Read the current transfer and authorization. A terminal transfer can appear before the authorization update finishes. Wait for consistent evidence before fulfilment.

The engine supports partial captures. A refund currently uses a separate transfer referencing the captured transfer.

## 4. Proposed checkout relationships

```mermaid
erDiagram
    MERCHANT ||--o{ ORDER_REFERENCE : scopes
    ORDER_REFERENCE ||--o| PAYMENT_INTENT : identifies
    PAYMENT_INTENT ||--o{ ATTEMPT : tracks
    ATTEMPT ||--o| COLLECTION : produces
    COLLECTION ||--o{ REFUND : permits
    COLLECTION ||--o{ DISPUTE : concerns
    COLLECTION ||--o{ ALLOCATION : funds
    OBLIGATION ||--o{ ALLOCATION : receives
```

The diagram covers the sample checkout and its future billing extension. An allocation records how much of a collection a biller applies to an obligation.

- The application owns the order, inventory and fulfilment. A merchant profile restricts payment destinations.
- Keep one intent per merchant order per run. Retain it across rejected attempts. Allow only one active or unresolved attempt and one successful collection across the entire intent.
- A collection records the actual amount and references a confirmed capture or completed direct transfer. The first store requires full payment. A partial capture blocks automatic fulfilment and another full charge pending review.
- Each refund has its own identity and links to its return transfer once dispatched. A dispute records contested value, evidence and adjustments.
- One event may have several deliveries. Preserve event identity across retries. Match statement rows independently and leave ambiguous matches open. Reimport must produce no financial effect.

## 5. Lifecycle and recovery

```mermaid
flowchart TD
    I[Payment intent] --> A[Attempt]
    A --> D{Evidence}
    D -->|Uncertain| R[Resolve original operation]
    R --> D
    D -->|Rejected and clear| N{Retry eligible?}
    N -->|Yes| A
    N -->|No| X[Stop]
    D -->|Hold only| H[Capture or release]
    H -->|Capture| D
    H -->|Released| X
    D -->|Full collection posted| C[Record collection]
    C --> F[Fulfil once]
    C --> Q[Reconcile]
    C --> T[Track refunds and disputes]
```

These are business decisions. They add no engine states. Unresolved work waits for new evidence or controlled recovery.

Scope a command key by merchant, original run and command kind. Include project identity before shared hosting. Compare a canonical request fingerprint and reject changed payloads. Preserve engine uniqueness rules. Never silently move a retry into another run.

Reserve the attempt and its operation identity before dispatch. Link order, intent, attempt, transaction, leg, journal, event and delivery identifiers. Guard collection by order even when request keys differ. Guard fulfilment by order even when event IDs differ. Reconcile a lost shipment reply with the delivery provider before resubmitting.

## 6. Financial invariants and worked tests

Use exact decimal arithmetic such as Java `BigDecimal`. Follow each wire contract. ADR 0006 specifies eight fractional digits for ledger amounts, including signed values such as `-0.00000001`.

Every posted journal balances per currency. Verify the intended accounts separately. Available plus reserved equals settled for the modeled account. Preserve an uncertain capture’s reservation. Compare each independent balance with its own opening position.

Run both cases with fresh platform and participant fixtures, USD, no fees and no unrelated activity. The table shows platform balances.

| Step | Customer settled | Reserved | Available | Merchant settled |
| --- | ---: | ---: | ---: | ---: |
| Start | 100 | 0 | 100 | 20 |
| Authorize 50 | 100 | 50 | 50 | 20 |
| A only — capture unresolved before posting | 100 | 50 | 50 | 20 |
| Collection confirmed and posted | 50 | 0 | 50 | 70 |
| Duplicate success event | 50 | 0 | 50 | 70 |
| Refund 15 confirmed | 65 | 0 | 65 | 55 |

```mermaid
sequenceDiagram
    participant S as Store
    participant F as FinSim
    participant B as Bank
    S->>F: Capture USD 50
    F->>B: Execute operation
    alt A. Bank reply lost
        B--xF: Processed, reply lost
        F-->>S: UNKNOWN
        S->>F: Resolve original transfer
        F->>B: Query debit and credit legs
        alt Credit outcome still inconclusive (ADR 0001)
            B-->>F: Debit confirmed, credit inconclusive
            F-->>S: UNKNOWN (keep USD 50 reserved, 0 fulfilments)
            S->>F: Retry resolve original transfer
            F->>B: Query original credit leg
        end
        B-->>F: Both legs confirmed
        F->>F: Finish capture posting once
        S->>F: Read current evidence
        F-->>S: Collection confirmed
        S->>S: Fulfil once
    else B. Store notification lost
        B-->>F: Success confirmed
        F->>F: Finish capture posting
        F--xS: Initial notification lost
        S->>F: Read current evidence
        F-->>S: Collection confirmed
        S->>S: Fulfil once
        F-->>S: Duplicate delivery 1 (same event ID)
        S->>S: Acknowledge without reshipping
        F-->>S: Duplicate delivery 2 (same event ID)
        S->>S: Acknowledge without reshipping
    end
```

**Case A.** The bank may already have moved funds while the platform remains uncertain. Under ADR 0001, a confirmed debit with an inconclusive credit query must keep the transfer `UNKNOWN`, preserve the USD 50 reservation, and permit zero fulfilments. Once both legs are confirmed complete, finish capture posting exactly once and allow fulfilment; repeated resolution must leave exactly one capture journal and one fulfilment.

**Case B.** The platform has already posted the collection. Deliver the missed event twice after the store retrieves the outcome. Verify one fulfilment from the store’s records.

**Both cases.** Verify one collection, one fulfilment and one USD 15 refund. The customer moves −35 and the merchant +35.

**Concurrent refunds.** With no disputes, subtract completed, pending and unresolved refunds from collected value, counting each once. USD 35 remains. Competing claims of 25 and 20 cannot both reserve capacity. Reserve atomically before dispatch. Release only after confirmed failure or safe cancellation. Block overlapping returns against contested funds until dispute allocation rules are agreed.

Build the first store in Spring Boot against existing APIs. Identify any notification harness or internal ledger checks needed. Repeat over HTTP with a non-JVM client and recreate both fixtures in CI.

## 7. Bounded contexts and expansion

Keep the Spring Modulith modular monolith. These boundaries describe ownership. Several can share a module.

| Context | Owns |
| --- | --- |
| Registry and parties | Network membership and capabilities in the registry. Synthetic identities and contextual roles in the proposed party model. |
| Transfers and authorizations | Participant operations, recovery, holds and capture evidence. |
| Ledger | Balanced journals, postings and account projections. |
| Simulation and faults | Runs, fixtures, clocks, snapshots and controlled failures. |
| Payments and returns | Merchant intents, attempts, collections, refund capacity and dispute claims. |
| Notifications and reconciliation | Delivery history, independent statements and discrepancies. |
| Billing and subscriptions | Invoice versions, allocations, mandates and one durable operation per scheduled occurrence. |
| Wallets and marketplaces | Funding sources, destinations, commissions and seller payables. A failed payout leaves the payable visible. |
| Clearing and settlement | Institutional obligations, instructions, liquidity, adjustments and finality. |

**Proposed M3.** Demonstrate checkout, recovery, fulfilment, refunds, disputes, reconciliation and replay. The financial proof ends at customer and merchant postings.

**Proposed M6.** Derive each eligible institutional obligation once. In a closed netting cycle, positions sum to zero per currency. Confirm settlement separately and correct final effects through linked adjustments.

**Example.** Bank A owes B 1,000. B owes C 700. C owes A 400. In one currency the net positions are A −600, B +300 and C +300. They sum to zero. The calculation establishes obligations. Settlement still requires execution evidence under the network rules.

## 8. Decisions before implementation

Define order-reference retention after archival, partial-capture handling beyond the first store and priority between refunds and disputes. Derive acceptance tests from the worked cases. Record significant contract or cross-module decisions through the project’s ADR process.

[Product vision](product-vision.md) · [Glossary](glossary.md) · [Roadmap](roadmap.md) · [OpenAPI](../contract/finsim-v1.openapi.yaml) · [Authorizations](architecture/authorizations.md) · [Ledger read design](adr/0006-ledger-read-api.md) · [Simulation lifecycle](architecture/simulation-lifecycle.md)
