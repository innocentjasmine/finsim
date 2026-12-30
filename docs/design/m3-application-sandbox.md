# FinSim M3 software design document

**Application checkout, recovery, reconciliation, disputes and replay**

Version 1.0 · Design for review · 28 December 2026

[Main 3204253](https://github.com/mhnuk2007/finsim/tree/32042535619e65a19d8ebbabe943c96d543481c8) · [SRS v1.0](https://github.com/mhnuk2007/finsim/blob/a3a0c39602b314fafc983446fa90fb1d2f92b82f/docs/requirements/m3-application-sandbox.md) · [Architecture #448](https://github.com/mhnuk2007/finsim/pull/448) · [Consultation #450](https://github.com/mhnuk2007/finsim/issues/450)

## 1. Design goal

A store loses the reply to a USD 50 checkout. It must recover the original payment, decide whether to ship and show why the buyer was charged once. A tester must be able to reproduce that decision from fresh data.

The design covers FR-01–24 and NFR-01–10. Checkout depends on the roadmap decision. Disputes, reconciliation and recorded replay remain independently testable against existing transfers. For transfer-only tests, bind a case to a verified completed transfer and its original parties. Never manufacture a merchant collection from an arbitrary transaction ID.

Use synthetic data, one merchant and one currency per fixture. Keep local development and CI self-hosted. Defer hosted checkout, manual merchant capture, webhooks, shared tenancy, FX and marketplace payouts. Institutional settlement belongs to proposed M6.

## 2. Existing implementation and proposed changes

| Baseline | Design consequence |
|---|---|
| Java 21, Spring Boot MVC, Spring Data JPA, PostgreSQL and Flyway | Extend the modular monolith in finsim-api. Use repository-managed versions. |
| TransferService executes, inspects, traces and resolves transfers | Preserve original transfer and leg identities. Keep bank calls inside the engine. |
| AuthorizationService manages platform holds, capture and void | Use one automatic final capture for the full amount. Existing partial capture remains available to platform clients. |
| Capture persists a pending attempt and transfer ID before bank calls | Recover this binding through a narrow engine query. A replayed capture response can be stale. |
| LedgerService owns journals and reservations | Commerce records references and projections. Only the engine requests financial postings. |
| SimulationRunContext supplies a work permit and run identity | Fence commands, recovery and reads to their original run. |

Everything below concerning merchant routes, tables, workers and access controls is proposed. Preserve existing network APIs, four mandatory participant operations and optional ATM behaviour. Keep /finsim/v1/payments behind the engine.

## 3. Components and trust boundaries

```mermaid
flowchart TD
    UI["Store UI"] --> Store["Spring Boot store"]
    Store --> DB["Store database"]
    Store -->|Commands, reads and polling| API["Merchant API"]
    Py["Python client"] --> API
    API --> Commerce["Commerce service"]
    Commerce --> State["Commands, claims and events"]
    Commerce --> Engine["Authorization and transfer services"]
    Engine --> Banks["Synthetic participants"]
    Engine --> Ledger["Ledger"]
    Harness["Operator harness"] --> Control["Lifecycle and fault controls"]
    Control --> Engine
    Harness --> Cases["Cases and replay"]
    Cases --> Commerce
    Cases --> Evidence["Statement and ledger evidence"]
```

Create one Spring Modulith application module, `commerce`, inside `finsim-api`. Keep the existing Gradle structure. Organize intent, recovery, returns, statements, disputes and event delivery as internal packages. Expose application services and immutable Java records. Keep entities and repositories private. The diagram shows interactions. It does not prescribe Java imports.

Commerce calls published engine services. Add narrow public query ports where evidence is missing. Keep simulation and ledger independent of commerce. Put lifecycle checks in an existing permitted coordination boundary or a neutral public contract after module review. Run ModularityTests and ArchitectureRulesTests before introducing dependencies.

### Module dependencies

```mermaid
flowchart TD
    Web["Commerce controllers"] --> C["Commerce application services"]
    C --> A["Authorization"]
    C --> T["Transfer"]
    C --> S["Simulation context"]
    C --> R["Private commerce repositories"]
    A --> L["Ledger"]
    T --> L
    S --> L
    T --> P["Participant integration"]
```

Arrows show selected allowed dependency directions. Engine modules must never import commerce. The engine owns its lookup interfaces and result types. Commerce translates those types at its boundary.

| Package relative to `io.github.mhnuk2007.finsim` | Responsibility |
|---|---|
| `commerce` | Public application services and immutable DTOs |
| `commerce.web` | Merchant endpoints, validation and error mapping |
| `commerce.internal.intent`, `commerce.internal.collection` | Objectives, attempts and confirmed collections |
| `commerce.internal.command`, `commerce.internal.recovery` | Durable asynchronous admission, execution and repair |
| `commerce.internal.refund`, `commerce.internal.claim` | Returns and shared capacity |
| `commerce.internal.event` | PostgreSQL outbox, scoped log and cursors |
| `commerce.internal.dispute`, `commerce.internal.reconciliation` | Case handling and independent statement matching |

Keep dispute and reconciliation inputs independent of checkout DTOs. A future module split must preserve transfer-only fixtures. Place cross-system replay orchestration in the operator harness so simulation never needs to import commerce.

### Reference clients

The reference store runs separately with its own database and credentials. It owns prices, inventory, orders, customer communication and shipping. A store-owned PaymentGateway port exposes create, confirm, inspect, cancel, refund, inspectRefund and readEvents. Implement it with Spring RestClient. Test a second deterministic adapter without changing order logic. Never switch adapters during recovery.

Use Python with direct HTTP calls and the same versioned fixtures and expected outcomes as the Java store. Share contract examples only. Run both clients against existing APIs in 3A and the merchant endpoints from 3B onward as each becomes available.

### Java service boundaries

These Java sketches illustrate separate source files. Imports, DTO definitions and wiring are omitted. Resolve scope from the authenticated context before calling a service. Mutation commands carry a stable key. The confirm response identifies an accepted attempt, with financial completion available through inspection.

```java
public interface CommerceService {
    PaymentIntentView create(CreatePaymentIntent command);
    PaymentAttemptView confirm(ConfirmPayment command);
    PaymentIntentView inspect(PaymentIntentQuery query);
    CancellationView cancel(CancelPayment command);
}
```

```java
public interface RefundService {
    RefundView create(CreateRefund command);
    RefundView inspect(RefundQuery query);
}
```

```java
public interface PaymentRecoveryService {
    RecoveryResult recover(RecoveryCommand command);
}
```

Expose recovery only to authorized workers and operators. Public Java interfaces do not automatically become merchant routes.

## 4. Provisioning and access

1. Start PostgreSQL, FinSim, two independent sample banks and the store with a versioned Compose fixture. Run Python as a separate client.
2. Pin fixture version, seed, clock origin, network, merchant, allowed currency, aliases and expected opening balances. Validate directory capabilities and independently probe readiness.
3. Fail setup before dispatch if required capabilities are missing. Report unavailable independent observations as incomplete verification.
4. Give each CI job separate databases, banks, volumes, ports, clock and fault state. Reuse identical business references across jobs to test isolation.

Expose only the store UI to the browser. Use a private merchant listener or route allowlist with a server-side fixture credential. Resolve environment, merchant and permitted destination on the server. Check ownership on every resource and evidence lookup. Deny direct store access to administrative routes and participant endpoints after the 3A experiment. Test denial from the store container.

Keep operator credentials separate. Use wall time for access expiry and worker health, virtual time for financial deadlines. Exclude secrets, real account details and unrestricted URLs from payloads, logs and exports.

## 5. Persistence and invariants

Let S denote environment, merchant and run. Use scoped foreign keys or equivalent enforced ownership checks. Persist a lifecycle generation for stale-work detection. A caller cannot select S by supplying an ID.

```mermaid
erDiagram
    INTENT ||--o{ ATTEMPT : tracks
    ATTEMPT ||--o{ ENGINE_BINDING : identifies
    INTENT ||--o| COLLECTION : confirms
    COLLECTION ||--o{ CLAIM : limits
    CLAIM ||--o| REFUND : reserves
    CLAIM ||--o| DISPUTE : contests
    DISPUTE ||--o{ CASE_ACTION : records
    INTENT ||--o{ EVENT : emits
```

| Proposed record | Key and durable facts |
|---|---|
| merchant_profile | Fixture version, network, destination, currency and synthetic aliases |
| payment_intent | Unique S + order reference, immutable money, state and version |
| payment_attempt | Intent, attempt number, funding alias, status and authorization ID. Partial unique index for one live, uncertain or review attempt per intent |
| commerce_command | Unique S + operation + key, target, canonical request, immutable accepted response and execution reference |
| engine_binding | Unique operation identity, engine key, run, expected request, authorization or transfer ID, owner, generation and last observation |
| commerce_work | Durable logical work record (ADR 0012 §10): unique per binding and step, execution or observation mode, owner token, epoch, lease, version, retry schedule, and original run and generation. Crash before in-memory wakeup must still rediscover pending work from storage alone without duplicate execution |
| collection | Unique intent and scoped source transfer, amount, currency, capture evidence and capacity version |
| return_claim | Collection, business reference, kind, amount, reserved or posted or released status and adjustment reference |
| dispute_action | Case, sequence, actor, rule version, deadline, reason and evidence |
| statement and statement_row | Source, statement ID, content fingerprint, row ID, raw synthetic fields and normalized values |
| reconciliation_result | Comparison window, evidence versions, candidates, classification and append-only reviews |
| event_stream and commerce_event | Scoped counter, event ID, position, resource version, transition and payload |
| scenario_record | Fixture and rule versions, ordered stimuli, observations and expected normalized results |

Store tables include orders, payment commands, received events, inbox checkpoints, fulfilment decisions and shipping jobs. Enforce one decision per order and one receipt per event per consumer. No foreign keys cross databases.

Use BigDecimal and exact scale-eight decimal strings. Validate positive input, permitted range and lexical precision before conversion. Reject excess fractional digits even when rounding could hide them. Use NUMERIC(22,8) subject to contract alignment. Normalize zero and preserve signed values in evidence. Validate currency separately. Verify journal balance per currency and expected account deltas.

## 6. Merchant HTTP contract

Proposed base /api/v1/commerce. Require Idempotency-Key on mutations. Validate before accepting work. Return a stable resource reference and current-state URL. Define schemas, examples and errors in OpenAPI before implementation.

| Method | Relative path | Result |
|---|---|---|
| POST | /payment-intents | 201, immutable order objective |
| POST | /payment-intents/{id}/confirm | 202, accepted attempt |
| GET | /payment-intents/{id} | 200, current state and evidence |
| POST | /payment-intents/{id}/cancel | 202, cancellation request |
| POST | /refunds | 202, reserved return |
| GET | /refunds/{id} | 200, return outcome |
| GET | /events?after={cursor}&limit=25 | 200, ordered page and next cursor |
| GET | /payment-intents?after={cursor} | 200, scoped recovery inventory |

Example creation with key order-1001-create

```json
{
  "orderReference": "ORDER-1001",
  "money": {"amount": "50.00000000", "currency": "USD"},
  "captureMode": "AUTOMATIC"
}
```

Confirm pi_1001 with a distinct key order-1001-confirm-1 and body {"fundingAlias":"buyer-a"}. A later GET might return

```json
{
  "id": "pi_1001", "orderReference": "ORDER-1001",
  "merchantId": "store-a", "simulationRunId": "run-a",
  "version": 4, "status": "PAID", "attemptId": "pa_1",
  "authorizationId": "auth_1", "transactionId": "tx_1",
  "money": {"amount": "50.00000000", "currency": "USD"},
  "collectedAmount": "50.00000000", "returnedAmount": "0.00000000",
  "recoveryRequired": false, "provenance": "SYNTHETIC",
  "evidence": "/api/v1/commerce/payment-intents/pi_1001/evidence"
}
```

The scoped evidence GET exposes sanitized references and consistency checks. Use 400 for invalid input, 401 for invalid credentials, 403 for forbidden operations, 404 for invisible resources, 409 for conflicting reuse or blocked transitions and 410 for expired cursors. Include a stable code, correlation ID and permitted recovery action. A timeout or 5xx leaves the client responsible for checking the original command.

## 7. Command processing and repair

```mermaid
sequenceDiagram
    participant S as Store
    participant C as Commerce
    participant E as Engine
    participant B as Bank
    S->>C: Confirm with stable key
    C->>C: Commit attempt and work identity
    C-->>S: 202 and attempt ID
    C->>E: Authorize and bind original capture
    E->>B: Original credit leg
    B--xE: Credit applied, reply lost
    E-->>C: UNKNOWN and transfer ID
    C->>E: Resolve original transfer
    E->>B: Check original leg
    B-->>E: Applied
    C->>E: Read current transfer and authorization
    E-->>C: Full capture confirmed
    C->>C: Commit collection and event
    S->>C: Read current payment
    S->>S: Commit one fulfilment decision
```

### Durable asynchronous processing

Use the committed work row as the queue. A bounded poller selects eligible work, skips locked rows and claims by expected version. Persist the next retry time and diagnostic after transient failures. Cap automated retries and escalate exhausted work to review without releasing uncertain reservations. Reclaim expired ownership for inspection first. Run the worker outside a surrounding transaction.

```java
@Service
final class PaymentProcessor {
    private final PaymentAdmission admission;
    private final FinancialGateway gateway;
    private final PaymentCompletion completion;

    PaymentProcessor(PaymentAdmission admission,
                     FinancialGateway gateway,
                     PaymentCompletion completion) {
        this.admission = admission;
        this.gateway = gateway;
        this.completion = completion;
    }

    void process(AttemptId attemptId) {
        var claim = admission.claim(attemptId);
        if (claim.isEmpty()) {
            return;
        }
        var work = claim.get();
        var result = gateway.executeOrRecover(work);
        completion.record(work, result);
    }
}
```

The worker coordinator holds the lifecycle permit around this call and validates the pinned generation. Admission and completion are separate Spring beans with short transactions. If the worker dies or the gateway throws before completion, the unfinished binding remains eligible for recovery. The gateway adapts public engine services and never calls banks directly.

**Admission transaction.** Persist the store command before HTTP. In FinSim acquire a work permit, verify scope, normalize the request and compare target and payload on key reuse. Lock the intent, enforce eligibility and commit the command receipt, attempt and work together. Concurrent inserts converge through unique constraints. Return the original receipt on identical reuse. Read current state separately.

**Dispatch.** Use short Spring transactions through separate beans or TransactionTemplate. Claim work with a conditional version update and owner token. Commit before engine calls. Give authorization, capture, void and each return distinct stable engine keys unique within the engine run. Never hold a commerce row lock during bank I/O or acquire a virtual clock lock while holding a database row.

### Recovering a lost engine response

```mermaid
sequenceDiagram
    participant C as Commerce
    participant E as Engine
    participant B as Bank
    C->>C: Persist stable operation key
    C->>E: Request capture
    E->>E: Bind key to transfer before dispatch
    E->>B: Apply original leg
    B-->>E: Applied
    E->>E: Commit confirmed outcome
    E--xC: Response lost
    C->>C: Restart and claim recovery
    C->>E: Lookup original binding
    E-->>C: Existing transaction ID
    C->>E: Inspect current evidence
    E-->>C: Full collection proven
    C->>C: Repair collection and event
```

Unlike a lost bank reply, this interruption occurs after the engine knows the outcome. The worker can repair commerce state without resending a leg.

```java
public interface FinancialOperationLookup {
    LookupResult find(OperationIdentity identity); // Found | NotFound | Conflict | Unavailable (ADR 0010)
}
```

```java
public record OperationBinding(
    String simulationRunId,
    String operationType,
    String authorizationId,
    String transactionId,
    String processingState,
    long version
) {}
```

Use the sketch as an engine-owned contract per operation family. OperationIdentity includes the pinned run, operation kind, stable engine key, target and canonical request evidence. Validate ownership before lookup. A mismatched target or payload raises a conflict. An empty result indicates no visible binding. An unavailable lookup must report an error. Either ID can be absent until assigned for that operation. The version is a concurrency check, never proof of payment.

**Identity recovery.** Add an engine-owned lookup by run, operation and stable key with payload verification returning typed `LookupResult` outcomes (`Found`, `NotFound`, `Conflict`, `Unavailable` per ADR 0010 §4). An absent row alone cannot prove that another worker will never send. Permit automatic execution after `NotFound` only when the engine atomically claims the same identity before any participant effect **and** all ADR 0010 §4 preconditions hold (valid downstream deduplication guarantees, stable leg identities, and confirmation that no unresolved effect is bypassed). `Unavailable` preserves reservations and permits bounded observation retries. `Conflict` stops execution immediately for investigation (`REVIEW`). A lease timeout alone never authorizes another charge.

**Completion transaction.** Read current engine evidence and apply it only to the expected run, owner, attempt and version. Confirm PAID only for matching parties, order, currency and exact full collection with consistent authorization and transfer evidence. Persist the collection, transition and outbox event together. A periodic repair worker revisits unfinished bindings after restart and reconstructs missing commerce transitions from durable engine evidence.

| Interruption | Recovery |
|---|---|
| Store loses acceptance response | Repeat the original command with its original key and read the resource |
| Worker loses engine ID | Query the durable binding. Block if identity remains unproven |
| Capture becomes UNKNOWN | Retain hold, resolve original transfer and refresh authorization |
| Destination rejects credit and reversal reply is lost | Keep `UNKNOWN` / `REVERSE_DEBIT`. Resolve the original transfer and verify the source reversal before evaluating hold release (Case F) |
| Capture rejected with residual hold | Void or prove release before permitting another attempt |
| Cancellation races confirmation | Serialize admission on intent. Once dispatch is possible, establish the outcome before reporting cancellation |
| Partial or conflicting evidence | Block full recollection and fulfilment. Record an investigation |
| Engine commits before commerce | Repair locally from engine evidence without another financial command |

Operator review displays original scope, keys in redacted form, attempt, last durable step, candidate evidence and missing observations. Pause dispatch, query original records and record the reason for any resolution. If proof remains unavailable, keep the case blocked. Never infer success from a balance or timestamp.

## 8. Event inbox and fulfilment

```mermaid
flowchart TD
    E["Confirmed engine evidence"] --> TX["Commerce completion transaction"]
    TX --> C["Collection"]
    TX --> S["Payment state"]
    TX --> O["Outbox event"]
    O --> I["Scoped merchant inbox"]
    I --> P["Store poller"]
    P --> R["Receipt and checkpoint transaction"]
    R --> W["Order worker"]
    W --> D["Decision and shipping job transaction"]
    D --> J["Shipping worker"]
```

The three commerce writes commit or roll back together. The store advances its checkpoint only with durable receipts. PostgreSQL supplies the pull log in M3 without a separate message broker.

Use the commerce event table as a transactional outbox and pull log. Enforce uniqueness on scope, resource, version and transition. Allocate positions under a per-stream row lock at the end of the transition transaction. This prevents a later commit from advancing a cursor past an earlier uncommitted event. Scope opaque cursors to stream, generation and position.

The store durably receives a page and advances its checkpoint in one transaction, marking receipts as independently discoverable pending work so a restart recovers them even without redelivery. A worker loads current payment evidence outside the transaction, then locks the order and ignores obsolete versions. Require matching scope, order, amount, currency and confirmed collection. Route orders already cancelled, refunded or disputed before shipping to business review.

**Binding shipment rule (Option A — last confirmed observation for M3):** Because the local order lock cannot serialize writes in the independent commerce database, the shipment decision becomes binding when the store commits its local decision after observing `PAID` at version `v` (keeping HTTP calls outside DB locks). If a competing `v+1` full refund or dispute event arrives afterward: block shipment if known before the decision; cancel the pending shipping job when possible if it has not yet been dispatched; suspend for investigation if shipping outcome is uncertain; or route to exception/manual review if already dispatched. *(A stricter version-fenced conditional fulfilment authorization remains a future option if required beyond M3.)* Include a deterministic integration test that pauses the order worker after reading version 4 `PAID`, commits the competing version 5 refund/dispute, and resumes the worker before delivering the version 5 event, asserting the specified outcome.

Commit the fulfilment decision and shipping job together. Use a stable shipping reference. After a lost shipping reply, inspect the provider or simulated receiver before retrying. Without lookup or deduplication, suspend shipment for investigation. A unique local decision cannot guarantee exactly one external delivery.

Retain keys and event history for the recoverable run in M3. On cursor expiry, obtain a fresh high-water mark, scan the scoped inventory using stable pagination, reconcile outstanding store orders, then consume events after that mark. Periodically inspect pending orders even when no events arrive. Reject earlier-generation deliveries.

## 9. Refunds, disputes and reconciliation

### Shared return capacity

Lock the collection before every reservation, release or posting. Subtract posted refunds, reserved refunds, posted chargebacks and contested reservations from the original collection. A claim occupies one bucket at a time. Reject an amount above capacity. Commit the reservation and command before dispatch. Map each refund to a separate reverse-direction transfer referencing the original capture. Preserve uncertain reservations.

Acquire locks in a consistent order for mutations that touch multiple records. Lock the intent when needed, then the collection, then its claim or case, then the event stream. Recheck capacity and version under lock. A status transition from reserved to posted consumes no additional capacity. A unique source and business reference stops a repeated request under a different key. Retry a database conflict only within a local transaction that has performed no external effect.

### Operator interfaces

Proposed private routes under /api/v1/sandbox-ops use scoped operator credentials and idempotent mutations.

| Operation | Behaviour |
|---|---|
| POST /statements and GET /statements/{id}/results | Validate, import and inspect independent evidence |
| POST /discrepancies/{id}/reviews | Append actor, reason, evidence and outcome |
| POST /disputes and GET /disputes/{id} | Reserve contested value and inspect case history |
| POST /disputes/{id}/actions | Record response, representment, escalation, arbitration or decision |
| POST /recordings, POST /recordings/{id}/export and POST /replays | Record, sanitize and replay a versioned scenario |
| GET /replays/{id} | Inspect progress, evidence and first divergence |

For M3 the operator harness acts as synthetic parties under explicit roles. Record the authenticated operator and simulated actor separately. Require case version and allowed action. Reject repeated business claims even under new request keys.

Admit a response only when its serialized virtual admission time is strictly before the deadline. At equality the deadline wins. Order actions and timer callbacks through the same scenario sequencer. Record the time and sequence before taking the case lock. Recheck the version and process overdue deadlines after restart.

Opening a dispute reserves capacity. A rejected claim releases it. An award creates one durable adjustment instruction linked to the source and decision. Use the engine for the compensating movement and retain the reservation until posting is proven. Separate an awarded case from a completed adjustment. A failed adjustment remains due for investigation. Corrections use new linked entries. No provisional credit in this first design.

### Statement algorithm

Import versioned JSON before CSV. Require independent source, account, window, statement ID and rows with ID, reference, direction, currency, exact amount and booking time. Reject malformed imports atomically with row diagnostics. Identical content under the same identity returns the prior result. Changed content under that identity conflicts.

Compare equivalent account perspectives over a half-open time window. Identify repeated business rows before matching. Use scoped original reference and account to find candidates, then compare direction, currency and amount. Preserve conflicting fields and all ambiguous candidates. Mark unmatched records on either side only when both sources cover the window. Missing source access means incomplete verification. Store comparison versions and explanations. Reviews never change money.

## 10. Recording, replay and lifecycle

Record fixture, application and rule versions, seed, opening positions, virtual clock changes, commands, fault draws, participant observations, causal order, delivery order and expected evidence. Export sanitized aliases and logical references. Validate the manifest before running. Block incompatible versions with a reason.

Rebuild fresh platform, bank and store fixtures. Reapply recorded stimuli and controlled scheduling barriers. Compare actual outcomes with recorded expectations. A stub replay must be labelled separately from independent bank execution. Normalize generated IDs by relationship. Compare amounts, ordered effects, account deltas, events, case history and fulfilment counts. Report the first mismatch with expected and actual evidence.

An engine snapshot does not restore external store or bank databases. Use fresh fixtures for end-to-end replay. Before reset or restore, stop admission, drain permits and check unresolved attempts, returns, adjustments and shipping work under lifecycle exclusion. Reject unsafe operations. On success invalidate old generation tokens and quarantine stale deliveries. During FAILED_RESTORE stop financial dispatch and require documented lifecycle recovery. Preserve existing boot-scoped snapshot restrictions.

## 11. Worked acceptance examples

### A. Lost credit reply

Platform values in USD, with no fees. The bank can be ahead of the platform during uncertainty.

| Observation | Buyer posted | Held | Available | Merchant posted |
|---|---:|---:|---:|---:|
| Opening | 100 | 0 | 100 | 20 |
| Authorized | 100 | 50 | 50 | 20 |
| Credit reply lost before platform posting | 100 | 50 | 50 | 20 |
| Original capture resolved | 50 | 0 | 50 | 70 |
| Refund 15 posted | 65 | 0 | 65 | 55 |

Verify one applied debit, one applied credit and one balanced HOLD_CAPTURE journal before refund. Net buyer and merchant changes after refund are −35 and +35.

### B. Missing notification

Commit payment version 4 and suppress delivery. The store finds version 4 by inspection and schedules shipment once. Deliver version 4 twice and version 3 last. Expect one decision, one shipping reference and no regression.

### C. Concurrent refunds

Collect 50 and post a refund of 15. Race returns of 25 and 20 against capacity 35. If 25 reserves first, reject 20. A lost response leaves 10 available. Definitive failure restores 35. Success leaves 10. Test the opposite winner too.

### D. Dispute overlap

Collect 50, dispute 20 and reject a refund of 35. Refund 30 and award 20. After the adjustment posts, total returned is 50. Repeat the decision with the same and different keys. Verify one adjustment. In a separate run reject the dispute after refunding 30 and verify capacity 20.

### E. Independent statement

For a complete window supply a matching credit T1, another row repeating T1, a T2 credit of 14 against expected 15, a T3 reference with two candidates and external-only T4. Omit internal T5. Expect matched, duplicate, conflicting, ambiguous, missing internally and missing externally respectively. Repeat import without new cases. Submit a malformed amount in a separate statement and verify zero rows accepted.

### F. Unsuccessful checkout with a lost reversal reply

[Matrix #455](https://github.com/mhnuk2007/finsim/pull/455) FC-024 extends transfer case FC-005a through the merchant boundary. Apply [ADR 0001](../adr/0001-resolving-unknown-transfers.md) and the [transition plan #456](https://github.com/mhnuk2007/finsim/pull/456) restart rehearsal. Unlike Case A, the destination has definitively refused the credit. The missing evidence concerns the source reversal.

```mermaid
sequenceDiagram
    participant C as Checkout worker
    participant E as Engine
    participant B as Buyer bank
    participant M as Merchant bank
    C->>E: Capture held USD 50
    E->>B: Debit 50
    B-->>E: Applied
    E->>M: Credit 50
    M-->>E: Rejected
    E->>B: Reverse original debit
    B--xE: Applied, reply lost
    Note over C,E: UNKNOWN with REVERSE_DEBIT
    Note over C: Restart with durable attempt
    C->>E: Resolve original transfer
    E->>B: Query reversal
    B-->>E: Status unavailable
    E-->>C: Still UNKNOWN
    Note over C: Block replacement under either key
    loop Resolve twice after status recovery
        C->>E: Resolve original transfer
        opt Reversal proof still needed
            E->>B: Query original reversal
            B-->>E: Completed
        end
        E-->>C: Original transfer REJECTED
    end
    C->>E: Inspect authorization and release eligible remainder
    E-->>C: Zero reserved
```

1. **Arrange.** Use independent USD 100/20 buyer and merchant fixtures. Pin the run, order, attempt, authorization, transfer and engine keys. Bind the source reversal to `<transactionId>-rev` with `reversalOf` pointing to the original transfer. Use a deterministic barrier after the source applies the reversal and before acknowledgement. Participant balances move from 100/20 to 50/20 and back to 100/20.
2. **Interrupt.** Suppress the reversal reply and keep reversal status unavailable. Restart the worker with its durable state, preserving the simulation run. Fence the former owner. If the run changed, quarantine the work. Never claim successful recovery from a fresh fixture.
3. **Race retries.** While blocked, confirm the same order with the original key and then a different key. Replay the immutable receipt for the equivalent command. For the new key return the existing active attempt or a conflict. Inspect current evidence separately. Assert one attempt, 50 reserved and no replacement dispatch, destination credit retry or fulfilment.
4. **Recover.** Restore status lookup and resolve the original transfer twice. Verify the applied reversal through its original identity. Both calls must report the original transfer as `REJECTED`. Read current authorization evidence, void any eligible remaining hold once and verify zero reserved. Only then allow a fresh attempt linked to the same order.
5. **Assert.** Compare participant records with the platform journal and store independently. Count one applied debit, zero applied merchant credits, one applied reversal and zero net movement per account. Require no successful `HOLD_CAPTURE` journal, collection, fulfilment decision or shipping job. Check the repeat resolution adds no effect. Preserve the full causal trace.

## 12. Delivery, tests and operations

| Phase | SRS coverage | Exit evidence |
|---|---|---|
| 3A | FR-01–03, T1 | Spring Boot and Python exercise current platform APIs. Run FC-024 through both clients and label all harness steps, including simulated notifications. Substitute the test adapter and measure onboarding |
| 3B | FR-04–08, T2 | Race keys and interrupt dispatch before the ID returns. Recover or block safely. FC-024 verifies original binding and same-key and new-key retries after restart |
| 3C | FR-09–13, T3 | Run A and B, cancellation races, partial capture, event repair and resynchronization. FC-024 verifies zero collection and fulfilment after compensation |
| 3D | FR-14–19, T4 and T5 | Run C and E, open disputes and verify shared capacity |
| 3E | FR-20–24, T5 and T6 | Run D, deadline boundaries, replay divergence, restart and lifecycle fencing |

Use JUnit, PostgreSQL Testcontainers, real HTTP clients and deterministic barriers. Run existing participant, module-boundary, OpenAPI and recovery regressions. Kill and restart workers at each commit boundary. Assert independent bank, platform, ledger and store evidence. Missing evidence is incomplete and blocks acceptance.

- NFR-01–04: require zero duplicate effects, safe restart, three equivalent fresh runs and two isolated parallel CI jobs.
- NFR-05–06: test cross-scope denial, redacted exports, both clients and existing contracts.
- NFR-07–08: report hardware, data volume, concurrency, throughput, p50/p95/p99, errors and backlog. Set budgets after 3A. Observe at least three first-time users and target a median of 15 minutes after prerequisites. Report downloads separately.
- NFR-09–10: trace order through attempt, transfer, legs, journal, event and shipping decision. Test keyboard navigation, visible focus and text status.

Track oldest unresolved work, blocked cases, outbox lag, pending adjustments and discrepancies. Keep individual IDs in restricted traces and use bounded metric labels. On growing backlog, pause new dispatch, preserve evidence and repair by original identity.

Use additive Flyway migrations with the next available versions. Test clean installation and upgrade. Enable read paths before writes. Roll back by stopping admission, draining or quarantining work and retaining compatible recovery readers. Never drop recovery data or restore only one database to undo financial effects.

## 13. Decisions before implementation

Review these decisions through the repository ADR process. Assign numbers from the register when proposals open.

| Gate | Decisions to record |
|---|---|
| Before 3B | Durable identity lookup and safe dispatch, merchant intent and attempt semantics, transaction boundaries and repair |
| Before 3C | Transactional outbox and cursor order, lifecycle exclusion and generation fencing |
| Before 3D | Shared refund and dispute capacity, independent statement matching |
| Before 3E | Dispute deadlines and linked adjustments, deterministic replay format and compatibility |

Confirm operator role simulation and return capacity after a corrected chargeback. Until correction policy is agreed, route affected collections to review.

Publish approved contracts, fixtures, migration and rollback guidance, client examples, test evidence and known limitations before release.
