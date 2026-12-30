# FinSim glossary

**Updated 28 December 2026**

Use this guide to read a trace, design a financial workflow or review a change. **FinSim** identifies project-specific behavior. **Proposed** identifies a design direction. Other entries explain industry or engineering vocabulary. Inclusion does not imply support. Check the [API catalogue](api-catalogue.md) for available operations and the [OpenAPI contract](../contract/finsim-v1.openapi.yaml) for exact wire values.

<a id="domains"></a>
## Browse by domain

[Alphabetical index](#index) · [Worked example](#example) · [References](#sources)

1. [Money and accounts](#domain-1)
2. [Participants and payment routes](#domain-2)
3. [Payment lifecycle](#domain-3)
4. [FinSim states and recovery](#domain-4)
5. [Accounting and financial evidence](#domain-5)
6. [Applications and collections](#domain-6)
7. [Clearing, settlement and cross-border payments](#domain-7)
8. [Simulation and testing](#domain-8)
9. [Software architecture and delivery](#domain-9)
10. [Standards and regional examples](#domain-10)
11. [Banking institutions and access](#domain-11)
12. [Accounting and credit](#domain-12)
13. [Distributed systems and concurrency](#domain-13)
14. [Security, identity and compliance](#domain-14)
15. [Software design, requirements and verification](#domain-15)

<a id="domain-1"></a>
## 1. Money and accounts

| Term | Meaning |
| --- | --- |
| <a id="term-money-and-currency"></a>Money and currency | Money represents value. Currency identifies the unit, such as PKR or USD. Never add different currencies without an explicit conversion. |
| <a id="term-commercial-bank-money"></a>Commercial bank money | A deposit is an asset of the customer and a liability of the bank. |
| <a id="term-central-bank-reserves"></a>Central bank reserves | Balances eligible institutions hold with a central bank, often used for interbank settlement. |
| <a id="term-e-money"></a>E-money | Electronically stored monetary value issued against funds. A wallet may also simply store payment credentials. |
| <a id="term-cbdc"></a>CBDC | Central bank digital currency, a digital liability of a central bank. |
| <a id="term-digital-asset-and-stablecoin"></a>Digital asset and stablecoin | A digital asset may represent a right or value. A stablecoin targets a reference value. Its backing and redemption terms vary. |
| <a id="term-account-reference"></a>Account reference | An institution’s identifier for an account. Treat it as text and preserve leading zeros. |
| <a id="term-composite-account-identity"></a>Composite account identity | **FinSim.** Institution ID and account reference identify the account. Add currency and simulation run to select a platform balance. |
| <a id="term-opening-balance-and-delta"></a>Opening balance and delta | Starting position and subsequent change. Delta equals current minus opening balance. |
| <a id="term-settled-balance"></a>Settled balance | **FinSim.** Posted account position before deducting outstanding holds. It does not prove interbank settlement. |
| <a id="term-reserved-balance"></a>Reserved balance | Amount held for a possible future capture. |
| <a id="term-available-balance"></a>Available balance | **FinSim.** Settled minus reserved. A hold of 20 against 100 leaves 80 available. |
| <a id="term-precision-and-scale"></a>Precision and scale | Precision counts total decimal digits. Scale counts fractional digits. FinSim ledger amounts use exact decimal arithmetic with eight fractional digits. |

[Domains](#domains) · [Index](#index)

<a id="domain-2"></a>
## 2. Participants and payment routes

| Term | Meaning |
| --- | --- |
| <a id="term-payer-and-payee"></a>Payer and payee | Party making a payment and intended recipient. A merchant sells goods or services. A biller presents an obligation for collection. |
| <a id="term-institution-and-participant"></a>Institution and participant | An institution is an organization or simulated service. A participant takes part in a network under its rules. |
| <a id="term-registry-and-directory"></a>Registry and directory | **FinSim.** The registry manages institutions, networks and membership. The directory exposes eligible participants in a network. |
| <a id="term-capability"></a>Capability | A supported operation. Current values include ACCOUNT_DEBIT, ACCOUNT_CREDIT, STATUS_QUERY and CASH_DISPENSE. Registration, availability and capability are separate facts. |
| <a id="term-issuer-and-acquirer"></a>Issuer and acquirer | The issuer provides the payment instrument. The acquirer enables a merchant to accept payments under a scheme. |
| <a id="term-gateway-processor-and-switch"></a>Gateway, processor and switch | A gateway accepts integration requests. A processor handles payment messages. A switch routes them between participants. One provider can perform several roles. |
| <a id="term-psp-pso-and-emi"></a>PSP, PSO and EMI | Payment service provider, payment system operator and electronic money institution. Their permitted activities depend on jurisdiction. |
| <a id="term-payfac-and-sub-merchant"></a>PayFac and sub-merchant | A payment facilitator supports payment acceptance for merchants it onboards under an acquiring arrangement. |
| <a id="term-instrument-channel-and-rail"></a>Instrument, channel and rail | What funds or initiates payment, where it is initiated and which infrastructure carries it. A debit card, checkout page and card network are three different things. |
| <a id="term-scheme"></a>Scheme | Rules governing participation and transaction handling. A payment rail provides the infrastructure for execution. |
| <a id="term-push-and-pull"></a>Push and pull | In a push, the payer initiates the movement. In a pull, the collecting party initiates under prior authority. |
| <a id="term-mandate-and-request-to-pay"></a>Mandate and request to pay | A mandate gives authority under stated conditions. A request to pay asks the payer to initiate or approve payment. |
| <a id="term-p2p-p2m-b2b-and-g2p"></a>P2P, P2M, B2B and G2P | Person to person, person to merchant, business to business and government to person. These identify parties, not rails. |
| <a id="term-on-us-and-interbank"></a>On-us and interbank | An on-us operation stays within one institution. An interbank operation involves separate banks. |

[Domains](#domains) · [Index](#index)

<a id="domain-3"></a>
## 3. Payment lifecycle

| Term | Meaning |
| --- | --- |
| <a id="term-transaction-transfer-and-payment"></a>Transaction, transfer and payment | Transaction is the broad operation. Transfer describes movement of value. Payment describes the obligation being satisfied. |
| <a id="term-order-and-invoice"></a>Order and invoice | An order records a business request. An invoice states an amount due. Neither proves collection. |
| <a id="term-payment-intent-and-attempt"></a>Payment intent and attempt | **Proposed.** An intent represents one collection objective. An attempt records one effort to satisfy it. Retrying a transport call need not create a new attempt. |
| <a id="term-leg"></a>Leg | One participant operation within a workflow, such as a source debit or destination credit. |
| <a id="term-authentication-and-authorization"></a>Authentication and authorization | Authentication checks identity. Access authorization checks permissions. Payment authorization approves a financial operation and may reserve funds. |
| <a id="term-hold-and-capture"></a>Hold and capture | A hold reserves funds. Capture collects some or all of the authorized amount. In FinSim an uncertain capture keeps funds reserved until resolution. |
| <a id="term-partial-and-final-capture"></a>Partial and final capture | A partial capture collects less than the remaining hold. A successful final capture releases any unused remainder. |
| <a id="term-void-and-expiry"></a>Void and expiry | A void releases unused authorization by request. Expiry releases the unused hold at its deadline unless a capture is pending or unresolved. In that case, the reservation is preserved until the outcome is known, after which any unused remainder is released. Neither refunds an earlier capture. |
| <a id="term-reversal-and-compensation"></a>Reversal and compensation | A reversal offsets a prior effect. Compensation corrects a workflow, sometimes for only the unfulfilled amount. |
| <a id="term-refund"></a>Refund | A return of collected funds. FinSim currently uses a new transfer referencing the capture. Dedicated refund tracking is proposed. |
| <a id="term-dispute-and-chargeback"></a>Dispute and chargeback | A dispute challenges a transaction. A chargeback is a financial action under dispute rules. Representment submits evidence contesting it. |
| <a id="term-fulfilment"></a>Fulfilment | The application delivers goods or grants access. A successful payment and a fulfilled order are separate facts. |
| <a id="term-atm-dispense"></a>ATM dispense | Cash delivery by a simulated automated teller machine. A confirmed debit does not prove cash was dispensed. |
| <a id="term-partial-dispense"></a>Partial dispense | Less cash was dispensed than requested. For a debit of 100 and confirmed dispense of 60, the unfulfilled amount is 40. |

[Domains](#domains) · [Index](#index)

<a id="domain-4"></a>
## 4. FinSim states and recovery

| Term | Meaning |
| --- | --- |
| <a id="term-created-accepted-in-progress"></a>CREATED, ACCEPTED, IN_PROGRESS | Transfer created, accepted for processing or being executed. None proves completion. |
| <a id="term-completed-and-rejected"></a>COMPLETED and REJECTED | Confirmed transfer success or definitive rejection. Inspect the reason and any compensating operations. |
| <a id="term-unknown"></a>UNKNOWN | Evidence is insufficient to determine the final transfer outcome. Resolve the original operation before attempting another collection. FAILED is not a FinSim transfer state. |
| <a id="term-authorization-states"></a>Authorization states | AUTHORIZED, PARTIALLY_CAPTURED, CAPTURED, VOIDED and EXPIRED describe the hold lifecycle. Check the linked transfer separately. |
| <a id="term-dispense-outcomes"></a>Dispense outcomes | DISPENSED, PARTIALLY_DISPENSED, NOT_DISPENSED and DIAGNOSTICS_PENDING describe ATM evidence. Pending diagnostics do not mean zero cash. |
| <a id="term-pending-action"></a>Pending action | NONE, RETRY_CREDIT, REVERSE_DEBIT, QUERY_DISPENSE or COMPENSATE_UNFULFILLED indicates the recovery work identified by the engine. |
| <a id="term-idempotency-key"></a>Idempotency key | Client-supplied identity for a command within its documented scope. Reuse the original key and payload for a replay. Conflicting reuse can return HTTP 409. |
| <a id="term-transaction-id-and-correlation-id"></a>Transaction ID and correlation ID | The transaction ID identifies a financial operation. A correlation ID connects related work across services. Neither automatically deduplicates a request. |
| <a id="term-retry-replay-and-resolution"></a>Retry, replay and resolution | Retry repeats a call. An idempotent replay retrieves the original effect without repeating it. Resolution gathers evidence and performs permitted recovery. |
| <a id="term-stale-in-progress"></a>Stale IN_PROGRESS | Execution has exceeded the configured age for recovery consideration. Age alone does not establish success or rejection. |
| <a id="term-technical-error-and-business-rejection"></a>Technical error and business rejection | A transport error may leave the effect unknown. A valid participant reply can communicate a rejection even when HTTP delivery succeeds. |

[Domains](#domains) · [Index](#index)

<a id="domain-5"></a>
## 5. Accounting and financial evidence

| Term | Meaning |
| --- | --- |
| <a id="term-ledger-journal-entry-and-posting"></a>Ledger, journal entry and posting | The ledger records financial effects. A journal entry groups postings. Each posting records an account, direction, amount and currency. |
| <a id="term-debit-and-credit"></a>Debit and credit | Accounting directions. Debits normally increase assets and expenses. Credits normally increase liabilities, equity and income. Specify whose books you are reading. |
| <a id="term-double-entry"></a>Double entry | For each currency in a posted journal entry, total debits equal total credits. More than two postings are possible. |
| <a id="term-append-only-history"></a>Append-only history | Corrections add linked entries. Previously posted financial history remains intact. |
| <a id="term-projection"></a>Projection | A derived view such as an account balance. A platform projection and an independent participant balance may have different starting values. |
| <a id="term-provenance"></a>Provenance | Origin of a record. FinSim labels simulated financial data SYNTHETIC. |
| <a id="term-reconciliation"></a>Reconciliation | Compare independently recorded effects. Missing, duplicate, late or inconsistent records are discrepancies, sometimes called breaks. |
| <a id="term-statement"></a>Statement | A source’s record of movements and balances over a period. A statement row needs a stable identity for safe reimport. |
| <a id="term-account-inquiry"></a>Account inquiry | **Proposed participant capability.** Read a participant’s current balance independently. A balance change alone cannot identify which transaction caused it. |
| <a id="term-invariant"></a>Invariant | A rule that must hold across valid operations, such as balanced journals or a limit on total refundable value. |

[Domains](#domains) · [Index](#index)

<a id="domain-6"></a>
## 6. Applications and collections

| Term | Meaning |
| --- | --- |
| <a id="term-pay-in-and-payout"></a>Pay-in and payout | A pay-in collects funds. A payout sends funds to a beneficiary. A failed seller payout need not invalidate a customer payment. |
| <a id="term-bill-presentment-and-aggregator"></a>Bill presentment and aggregator | Presentment provides current bill details. An aggregator connects collecting institutions to multiple billers. |
| <a id="term-recurring-collection-and-dunning"></a>Recurring collection and dunning | Collection repeats on a schedule. Dunning manages missed payments, reminders and permitted retries. |
| <a id="term-installment-and-bnpl"></a>Installment and BNPL | An installment is one scheduled payment. Buy now, pay later arrangements defer or divide the purchase obligation. |
| <a id="term-split-commission-and-payable"></a>Split, commission and payable | A split allocates proceeds. On a 100 sale with 15 commission, the platform owes the seller 85 before other adjustments. |
| <a id="term-escrow-and-conditional-release"></a>Escrow and conditional release | Escrow involves holding value under agreed conditions. FinSim could simulate release rules without providing actual custody. |
| <a id="term-mdr-interchange-and-scheme-fees"></a>MDR, interchange and scheme fees | Merchant discount rate describes merchant acceptance charges. Interchange and network fees are distinct components under applicable arrangements. |
| <a id="term-refundable-capacity"></a>Refundable capacity | **Proposed.** Captured amount less completed, pending and unresolved refund amounts, counting each once. Competing disputes also need an explicit policy. |

[Domains](#domains) · [Index](#index)

<a id="domain-7"></a>
## 7. Clearing, settlement and cross-border payments

**Proposed scope.** M3 demonstrates customer and merchant postings. The expanded vision places institutional clearing and settlement in M6.

| Term | Meaning |
| --- | --- |
| <a id="term-clearing"></a>Clearing | Exchange and validate instructions and establish what participants owe. May include netting. |
| <a id="term-settlement-and-finality"></a>Settlement and finality | Settlement discharges an obligation. Finality marks the point at which that settlement is irrevocable and unconditional under the governing rules. A later adjustment is a separate operation. |
| <a id="term-gross-settlement-and-rtgs"></a>Gross settlement and RTGS | Gross settlement handles each obligation individually. Real-time gross settlement processes eligible instructions individually in real time. |
| <a id="term-bilateral-and-multilateral-netting"></a>Bilateral and multilateral netting | Offset obligations between two parties or across a group. Net positions sum to zero within a closed cycle per currency. |
| <a id="term-deferred-net-settlement"></a>Deferred net settlement | Settle net obligations at scheduled times. Fast customer confirmation alone does not identify the interbank settlement model. |
| <a id="term-liquidity-and-prefunding"></a>Liquidity and prefunding | Liquidity is capacity to meet obligations when due. Prefunding places resources in advance. Intraday credit can add spending capacity without increasing owned funds. |
| <a id="term-queue-and-gridlock"></a>Queue and gridlock | Instructions may wait for funds. Gridlock occurs when mutually dependent payments cannot progress individually. A coordinated release must satisfy each participant’s constraints. |
| <a id="term-correspondent-bank-nostro-and-vostro"></a>Correspondent bank, nostro and vostro | A bank provides account services to another bank. The same balance is our account with them, nostro, and their account with us, vostro. |
| <a id="term-fx-and-pvp"></a>FX and PvP | Foreign exchange converts currencies. Payment versus payment makes settlement of one currency conditional on settlement of the other. |
| <a id="term-ach-and-swift"></a>ACH and SWIFT | An automated clearing house exchanges instructions for clearing. SWIFT provides financial messaging. A message alone does not settle funds. |

[Domains](#domains) · [Index](#index)

<a id="domain-8"></a>
## 8. Simulation and testing

| Term | Meaning |
| --- | --- |
| <a id="term-demo-live-and-offline"></a>Demo, Live and offline | Demo runs in the browser. Live calls a FinSim API. Offline scenarios use local fixtures. Live still means synthetic funds. |
| <a id="term-fixture-seed-and-determinism"></a>Fixture, seed and determinism | A fixture provides starting state. A seed initializes a pseudo-random sequence. Reproduction also depends on versions, ordering, clocks and participant state. |
| <a id="term-virtual-time-and-wall-time"></a>Virtual time and wall time | Virtual time controls simulated deadlines. Wall time governs operational time and security freshness checks. |
| <a id="term-fault-injection"></a>Fault injection | Introduce controlled behavior such as DELAY, TIMEOUT or DUPLICATE_DELIVERY at a chosen workflow stage. |
| <a id="term-before-processing"></a>BEFORE_PROCESSING | Model a timeout before the operation is processed. Distinguish the injected ground truth from evidence available to the caller. |
| <a id="term-response-lost-after-processing"></a>RESPONSE_LOST_AFTER_PROCESSING | The participant processes the request but its reply is lost. Processing may have resulted in approval or rejection. |
| <a id="term-trace"></a>Trace | Ordered evidence of stages, calls, faults and state changes. Several outbound calls can represent one logical leg. |
| <a id="term-simulation-run"></a>Simulation run | Scope for an execution and its history. A run ID does not establish access rights. |
| <a id="term-snapshot-restore-and-reset"></a>Snapshot, restore and reset | Snapshot captures supported state. Restore starts from a snapshot. Reset starts from a baseline. Neither rewinds independent participants. Current restore requires the original JVM boot. |
| <a id="term-scenario-dsl-and-replay"></a>Scenario DSL and replay | A domain-specific language describes fixtures, actions and assertions. Scenario replay repeats an experiment. Request replay repeats one command. |
| <a id="term-assertion-and-conformance"></a>Assertion and conformance | An assertion checks an expectation. Conformance tests verify specified participant behavior. A skipped observation cannot prove a balance movement. |

[Domains](#domains) · [Index](#index)

<a id="domain-9"></a>
## 9. Software architecture and delivery

| Term | Meaning |
| --- | --- |
| <a id="term-api-openapi-and-sdk"></a>API, OpenAPI and SDK | An application programming interface exposes operations. OpenAPI describes an HTTP contract. A software development kit supplies client tools. |
| <a id="term-platform-api-and-participant-api"></a>Platform API and participant API | Applications call FinSim through /api/v1. FinSim calls participant operations under /finsim/v1. A participant payment leg is not merchant checkout. |
| <a id="term-adapter"></a>Adapter | Translates an application interface into provider-specific calls. A replacement adapter must account for different recovery and refund rules. |
| <a id="term-modular-monolith-and-spring-modulith"></a>Modular monolith and Spring Modulith | A single deployable application with explicit internal modules. Spring Modulith supports verifying module boundaries and dependencies. |
| <a id="term-aggregate-and-state-machine"></a>Aggregate and state machine | An aggregate protects related business rules. A state machine defines allowed transitions and their conditions. |
| <a id="term-database-transaction-and-financial-transaction"></a>Database transaction and financial transaction | A database transaction commits or rolls back local changes. A financial workflow can span multiple services and local commits. |
| <a id="term-jpa-hibernate-and-flyway"></a>JPA, Hibernate and Flyway | Jakarta Persistence defines Java persistence APIs. Hibernate implements them. Flyway manages versioned database migrations. |
| <a id="term-outbox-and-event-inbox"></a>Outbox and event inbox | An outbox records events with the local change in one commit. An inbox exposes or tracks received events. Delivery can still repeat. |
| <a id="term-webhook-and-deduplication"></a>Webhook and deduplication | A webhook sends an HTTP notification. Consumers recognize repeated event IDs and separately guard the business effect, such as shipping once. |
| <a id="term-at-least-once-delivery"></a>At-least-once delivery | A message may arrive repeatedly. Durable processing and idempotent consumers are necessary to prevent repeated effects. |
| <a id="term-ci-cd-and-testcontainers"></a>CI/CD and Testcontainers | Continuous integration and delivery automate checks and releases. Testcontainers provisions disposable dependencies such as PostgreSQL for tests. |
| <a id="term-sdlc-srs-and-sdd"></a>SDLC, SRS and SDD | Software development life cycle, software requirements specification and software design document. Requirements define observable behavior. Design explains implementation. |
| <a id="term-adr-and-traceability"></a>ADR and traceability | An architecture decision record explains a choice and its trade-offs. Traceability connects requirements to decisions, code and verification. Accepted does not mean implemented. |
| <a id="term-rbac-and-tenant-isolation"></a>RBAC and tenant isolation | Role-based access control assigns permissions. Tenant isolation separates data and operations across customers or projects. |

[Domains](#domains) · [Index](#index)

<a id="domain-10"></a>
## 10. Standards and regional examples

These references provide context. FinSim does not claim live connectivity or scheme certification.

| Term | Meaning |
| --- | --- |
| <a id="term-iso-4217-iban-and-bic"></a>ISO 4217, IBAN and BIC | Currency codes, international bank account numbers and business identifier codes identify different things. |
| <a id="term-iso-8583-and-iso-20022"></a>ISO 8583 and ISO 20022 | ISO 8583 describes card-originated transaction messages. ISO 20022 provides a financial messaging model and message definitions. |
| <a id="term-pain-pacs-and-camt"></a>pain, pacs and camt | ISO 20022 message families for payment initiation, clearing and settlement, and cash management. Examples include pain.001, pacs.008 and camt.053. |
| <a id="term-pos-qr-and-nfc"></a>POS, QR and NFC | Point of sale, quick response code and near-field communication describe acceptance or initiation mechanisms. |
| <a id="term-pan-token-and-3ds"></a>PAN, token and 3DS | A primary account number identifies a card account. A token substitutes for sensitive payment data. 3-D Secure supports online cardholder authentication. Use synthetic aliases only. |
| <a id="term-kyc-aml-and-pci-dss"></a>KYC, AML and PCI DSS | Know your customer, anti-money laundering and the Payment Card Industry Data Security Standard. FinSim does not perform real identity checks or certify compliance. |
| <a id="term-sbp-raast-and-prism"></a>SBP, Raast and PRISM+ | State Bank of Pakistan, Pakistan’s instant payment system and its large-value settlement infrastructure, respectively. |
| <a id="term-1link-1bill-and-ibft"></a>1LINK, 1BILL and IBFT | Pakistan examples of a payment infrastructure operator, a bill payment service and interbank funds transfer. |

[Domains](#domains) · [Index](#index)

<a id="domain-11"></a>
## 11. Banking institutions and access

| Term | Meaning |
| --- | --- |
| <a id="term-central-bank"></a>Central bank | A monetary authority that may issue currency, provide settlement accounts and oversee payment systems. |
| <a id="term-commercial-bank"></a>Commercial bank | Accepts deposits, extends credit and provides payment services. |
| <a id="term-microfinance-bank"></a>Microfinance bank | A bank serving customers such as small enterprises and households with limited access to conventional banking. |
| <a id="term-digital-bank-neobank"></a>Digital bank / Neobank | A digital bank delivers banking primarily online. Neobank describes an app-led provider that may rely on a partner bank. Check who holds the deposit. |
| <a id="term-sponsor-bank-settlement-bank"></a>Sponsor bank / Settlement bank | A sponsor enables indirect access to a scheme. A settlement bank provides accounts through which obligations are discharged. One bank can do both. |
| <a id="term-custodian"></a>Custodian | Safeguards and administers assets for another party. |
| <a id="term-investment-bank"></a>Investment bank | Helps clients raise capital, underwrite securities or arrange transactions such as mergers. |
| <a id="term-money-transfer-operator-mto-remittance"></a>Money transfer operator (MTO) / Remittance | An MTO arranges transfers to recipients, often across borders. A remittance commonly refers to money sent home. |
| <a id="term-exchange-company"></a>Exchange company | A business authorized to exchange currencies and, where permitted, arrange transfers. |
| <a id="term-banking-as-a-service-baas-open-banking"></a>Banking as a service (BaaS) / Open banking | BaaS lets another business embed banking services through a provider. Open banking enables authorized third parties to access account data or initiate payments under defined permissions. |

[Domains](#domains) · [Index](#index)

<a id="domain-12"></a>
## 12. Accounting and credit

| Term | Meaning |
| --- | --- |
| <a id="term-assets-liabilities-equity"></a>Assets / Liabilities / Equity | Assets are controlled resources. Liabilities are present obligations. Equity is the residual interest. Assets equal liabilities plus equity. |
| <a id="term-revenue-expenses"></a>Revenue / Expenses | Revenue comes from ordinary activities. Expenses reflect resources consumed or obligations incurred. Receiving a deposit creates a liability for the bank. |
| <a id="term-general-ledger-gl-subledger"></a>General ledger (GL) / Subledger | The general ledger summarizes accounts. A subledger records detail, such as amounts owed to each seller. Its total should match the corresponding control account. |
| <a id="term-chart-of-accounts-trial-balance"></a>Chart of accounts / Trial balance | The chart lists account codes and purposes. A trial balance compares debit and credit totals. Equal totals cannot detect a posting to the wrong seller. |
| <a id="term-suspense-account-clearing-account-transit-account"></a>Suspense account / Clearing account / Transit account | Suspense holds unidentified items. Clearing matches related entries. Transit tracks value moving between locations or processing stages. Investigate old balances. |
| <a id="term-contra-account"></a>Contra account | Offsets a related account, such as an allowance reducing reported receivables. |
| <a id="term-accounts-receivable-ar-accounts-payable-ap"></a>Accounts receivable (AR) / Accounts payable (AP) | Amounts customers owe the business and amounts the business owes suppliers or sellers, respectively. |
| <a id="term-accrual-write-off"></a>Accrual / Write-off | Accrual recognizes an earned amount or incurred cost before cash changes hands. A write-off removes a carrying amount, for example an uncollectible receivable. |
| <a id="term-overdraft-credit-limit"></a>Overdraft / Credit limit | An overdraft lets an account go below zero. A credit limit caps borrowing under an agreement. |
| <a id="term-running-balance"></a>Running balance | Balance after each movement in a defined order. Equal timestamps need a stable tie-breaker. |
| <a id="term-booking-date-value-date"></a>Booking date / Value date | Booking records when an entry reaches the books. Value date determines when it takes economic effect, for example for interest. |

[Domains](#domains) · [Index](#index)

<a id="domain-13"></a>
## 13. Distributed systems and concurrency

| Term | Meaning |
| --- | --- |
| <a id="term-acid"></a>ACID | Atomicity, consistency, isolation and durability. A local database commit cannot by itself guarantee a remote credit. |
| <a id="term-base"></a>BASE | Basically available, soft state, eventual consistency. A design approach allowing replicas or views to converge over time. |
| <a id="term-strong-consistency-eventual-consistency"></a>Strong consistency / Eventual consistency | With linearizable reads, a read sees the latest completed write or a concurrent one. Eventually consistent copies converge if updates stop and replication succeeds. |
| <a id="term-optimistic-concurrency-control-occ-optimistic-locking"></a>Optimistic concurrency control (OCC) / Optimistic locking | Check a version when saving. If another request changed it, reload and recheck the business rule. JPA supports version fields with `@Version`. |
| <a id="term-pessimistic-locking"></a>Pessimistic locking | Acquire a lock before changing shared state. A competing writer may have to wait. |
| <a id="term-race-condition-deadlock"></a>Race condition / Deadlock | A race makes correctness depend on timing. A deadlock occurs when operations wait on each other in a cycle. |
| <a id="term-isolation-levels-serializable-transactions"></a>Isolation levels / Serializable transactions | Isolation controls what concurrent transactions can observe. Serializable commits have an effect equivalent to some serial order. An aborted transaction may need a full retry. |
| <a id="term-saga-pattern-compensating-transaction"></a>Saga pattern / Compensating transaction | A saga coordinates local commits. A compensation adds a corrective action for a confirmed effect. Resolve uncertain effects before compensating. |
| <a id="term-two-phase-commit-2pc"></a>Two-phase commit (2PC) | A coordinator asks participants to prepare, then records and communicates a commit or abort decision. Prepared participants may wait during failure. |
| <a id="term-circuit-breaker"></a>Circuit breaker | Temporarily stops calls to a failing dependency and later permits probes. It cannot resolve an earlier timeout. |
| <a id="term-retry-policy-exponential-backoff-jitter"></a>Retry policy / Exponential backoff / Jitter | Specify retryable failures, attempt limits and deadlines. Increase delays geometrically up to a cap and randomize them to spread load. |
| <a id="term-dead-letter-queue-dlq"></a>Dead-letter queue (DLQ) | Holds messages that could not be processed. Check prior effects before redelivery. |
| <a id="term-event-sourcing-cqrs"></a>Event sourcing / CQRS | Event sourcing rebuilds state from recorded events. Command query responsibility segregation separates write and read models. Either can be used independently. |
| <a id="term-exactly-once-processing-semantics"></a>Exactly-once processing semantics | One logical effect within a stated boundary despite retries. A broker guarantee alone does not cover an external shipment. |
| <a id="term-distributed-tracing-span"></a>Distributed tracing / Span | A trace connects work across services. A span describes one operation within it, such as a participant call. |
| <a id="term-correlation-id-causation-id"></a>Correlation ID / Causation ID | Correlation groups a workflow. Causation identifies the immediate trigger, such as the capture event that caused a receipt. |

[Domains](#domains) · [Index](#index)

<a id="domain-14"></a>
## 14. Security, identity and compliance

| Term | Meaning |
| --- | --- |
| <a id="term-customer-due-diligence-cdd-enhanced-due-diligence-edd"></a>Customer due diligence (CDD) / Enhanced due diligence (EDD) | CDD examines the customer, beneficial ownership and relationship purpose. EDD adds measures for higher risk. |
| <a id="term-counter-financing-of-terrorism-cft-financial-intelligence-unit-fiu"></a>Counter-financing of terrorism (CFT) / Financial intelligence unit (FIU) | CFT addresses terrorist financing. An FIU receives, analyzes and disseminates financial intelligence. |
| <a id="term-politically-exposed-person-pep"></a>Politically exposed person (PEP) | Someone entrusted with a prominent public function. This risk classification alone implies no wrongdoing. |
| <a id="term-tokenization-masking-encryption"></a>Tokenization / Masking / Encryption | Tokenization substitutes a reference. Masking hides parts of a displayed value. Encryption uses a key to protect confidentiality. |
| <a id="term-mutual-tls-mtls"></a>Mutual TLS (mTLS) | Both ends authenticate using certificates during transport setup. The application still decides which operations each peer may perform. |
| <a id="term-oauth-2-0-openid-connect-oidc-jwt"></a>OAuth 2.0 / OpenID Connect (OIDC) / JWT | OAuth delegates access. OIDC adds authentication. A JSON Web Token carries claims. A signed token may be readable. |
| <a id="term-hmac-digital-signature"></a>HMAC / Digital signature | A hash-based message authentication code uses a shared secret. A digital signature uses a private signing key and a public verification key. |
| <a id="term-nonce-replay-protection"></a>Nonce / Replay protection | A nonce is intended for one use in a stated scope. Check freshness and prior use to reject captured requests. Handle legitimate retries with idempotency. |
| <a id="term-hardware-security-module-hsm"></a>Hardware security module (HSM) | A device that protects keys and performs cryptographic operations within a controlled boundary. |
| <a id="term-rate-limiting-least-privilege"></a>Rate limiting / Least privilege | Limit requests over time and grant only required permissions. A checkout client should have no simulation reset privilege. |
| <a id="term-audit-trail"></a>Audit trail | A record of who did what, when and with what outcome. Exclude secrets and real payment credentials. |

[Domains](#domains) · [Index](#index)

<a id="domain-15"></a>
## 15. Software design, requirements and verification

| Term | Meaning |
| --- | --- |
| <a id="term-domain-driven-design-ddd-bounded-context-ubiquitous-language"></a>Domain-driven design (DDD) / Bounded context / Ubiquitous language | Model a business area using shared vocabulary within an explicit boundary. A checkout order and a ledger entry have different rules. |
| <a id="term-entity-value-object"></a>Entity / Value object | An entity has continuing identity. A value object compares by its contents, such as amount and currency. |
| <a id="term-aggregate-root"></a>Aggregate root | The entity through which changes to an aggregate are controlled. A payment might enforce a refund limit across its attempts. |
| <a id="term-domain-service-application-service"></a>Domain service / Application service | A domain service implements a business rule spanning objects. An application service coordinates a use case, including loading and saving state. |
| <a id="term-domain-event-integration-event"></a>Domain event / Integration event | A domain event records a fact within a model. An integration event communicates a selected fact under a contract for other systems. |
| <a id="term-repository-data-transfer-object-dto"></a>Repository / Data transfer object (DTO) | A repository loads and saves domain objects. A DTO carries data across a boundary, such as a Java record returned by a Spring controller. |
| <a id="term-dependency-inversion-hexagonal-architecture-ports-and-adapters"></a>Dependency inversion / Hexagonal architecture / Ports and adapters | Business logic depends on abstractions. In hexagonal architecture, ports define interactions and adapters implement or invoke them, for example through HTTP or JPA. |
| <a id="term-anti-corruption-layer"></a>Anti-corruption layer | Translates another system’s vocabulary and behavior to protect the local model. Preserve uncertainty when translating provider responses. |
| <a id="term-contract-first-development"></a>Contract-first development | Agree on observable requests, responses and errors before implementation. Check the running API against the contract. |
| <a id="term-requirements-traceability-matrix-rtm"></a>Requirements traceability matrix (RTM) | Maps each requirement to its decisions, implementation and tests. A table linking issues, ADRs and test cases can suffice. |
| <a id="term-non-functional-requirement-nfr-acceptance-criteria"></a>Non-functional requirement (NFR) / Acceptance criteria | An NFR defines a quality or constraint. Acceptance criteria specify observable conditions for completion, such as one fulfilment after two identical notifications. |
| <a id="term-property-based-testing"></a>Property-based testing | Generate many inputs and check a rule, such as balanced debits and credits for every valid journal. |
| <a id="term-mutation-testing-regression-testing"></a>Mutation testing / Regression testing | Mutation tests introduce small code changes to assess whether tests detect them. Regression tests catch the return of known defects. |
| <a id="term-consumer-driven-contract-testing"></a>Consumer-driven contract testing | Consumers describe interactions they rely on. Providers verify those expectations against their implementation. |
| <a id="term-xml-yaml-json"></a>XML / YAML / JSON | Extensible Markup Language, YAML Ain’t Markup Language and JavaScript Object Notation are data formats. A schema defines the expected structure. |
| <a id="term-application-sandbox"></a>Application sandbox | **Proposed.** An environment where developers exercise financial workflows with synthetic participants and inspect the resulting evidence without moving real money. |

[Domains](#domains) · [Index](#index)

<a id="example"></a>
## Worked example

A customer starts with USD 100 and a merchant with USD 20. A USD 50 hold leaves the customer USD 50 available. Capture succeeds, but the store misses the notification. The store verifies the result and fulfils once despite duplicate delivery. A USD 15 refund leaves customer and merchant balances of USD 65 and USD 55, assuming no fees or other activity.

The changes are −35 and +35. Those figures agree with the expected movement. To identify the payment, inspect its transaction and leg evidence. To prove fulfilment, inspect the store’s records. To prove institutional settlement, obtain separate settlement evidence.

<a id="sources"></a>
## References

- [FinSim roadmap](roadmap.md) · [Ledger architecture](architecture/ledger.md) · [Simulation lifecycle](architecture/simulation-lifecycle.md) · [Known limitations](known-limitations.md)
- [BIS CPMI glossary](https://www.bis.org/committees/cpmi/glossary) · [ISO 20022 message definitions](https://www.iso20022.org/iso-20022-message-definitions)
- [SBP payments infrastructure](https://www.sbp.org.pk/our-operations/payments-ecosystem-and-infrastructure) · [1LINK bill payment service](https://1link.net.pk/products-services/bill-payment-service/)
- [PostgreSQL transaction isolation](https://www.postgresql.org/docs/current/transaction-iso.html) · [OpenID Connect Core](https://openid.net/specs/openid-connect-core-1_0.html) · [FATF glossary](https://www.fatf-gafi.org/en/pages/fatf-glossary.html)

<a id="index"></a>
## Alphabetical index

[0–9](#letter-0) · [A](#letter-a) · [B](#letter-b) · [C](#letter-c) · [D](#letter-d) · [E](#letter-e) · [F](#letter-f) · [G](#letter-g) · [H](#letter-h) · [I](#letter-i) · [J](#letter-j) · [K](#letter-k) · [L](#letter-l) · [M](#letter-m) · [N](#letter-n) · [O](#letter-o) · [P](#letter-p) · [Q](#letter-q) · [R](#letter-r) · [S](#letter-s) · [T](#letter-t) · [U](#letter-u) · [V](#letter-v) · [W](#letter-w) · [X](#letter-x) · [Y](#letter-y) · [Z](#letter-z)

<a id="letter-0"></a>
### 0–9

[1BILL](#term-1link-1bill-and-ibft) · [1LINK](#term-1link-1bill-and-ibft) · [2PC](#term-two-phase-commit-2pc) · [3-D Secure](#term-pan-token-and-3ds) · [3DS](#term-pan-token-and-3ds)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-a"></a>
### A

[Acceptance criteria](#term-non-functional-requirement-nfr-acceptance-criteria) · [ACCEPTED](#term-created-accepted-in-progress) · [Account inquiry](#term-account-inquiry) · [Account reference](#term-account-reference) · [Accounts payable (AP)](#term-accounts-receivable-ar-accounts-payable-ap) · [Accounts receivable (AR)](#term-accounts-receivable-ar-accounts-payable-ap) · [Accrual](#term-accrual-write-off) · [ACH](#term-ach-and-swift) · [ACID](#term-acid) · [acquirer](#term-issuer-and-acquirer) · [Adapter](#term-adapter) · [adapters](#term-dependency-inversion-hexagonal-architecture-ports-and-adapters) · [ADR](#term-adr-and-traceability) · [Aggregate](#term-aggregate-and-state-machine) · [Aggregate root](#term-aggregate-root) · [aggregator](#term-bill-presentment-and-aggregator) · [AML](#term-kyc-aml-and-pci-dss) · [Anti-corruption layer](#term-anti-corruption-layer) · [AP](#term-accounts-receivable-ar-accounts-payable-ap) · [API](#term-api-openapi-and-sdk) · [Append-only history](#term-append-only-history) · [Application sandbox](#term-application-sandbox) · [Application service](#term-domain-service-application-service) · [AR](#term-accounts-receivable-ar-accounts-payable-ap) · [Assertion](#term-assertion-and-conformance) · [Assets](#term-assets-liabilities-equity) · [At-least-once delivery](#term-at-least-once-delivery) · [ATM dispense](#term-atm-dispense) · [attempt](#term-payment-intent-and-attempt) · [Audit trail](#term-audit-trail) · [Authentication](#term-authentication-and-authorization) · [authorization](#term-authentication-and-authorization) · [Authorization states](#term-authorization-states) · [Available balance](#term-available-balance)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-b"></a>
### B

[B2B](#term-p2p-p2m-b2b-and-g2p) · [BaaS](#term-banking-as-a-service-baas-open-banking) · [Banking as a service (BaaS)](#term-banking-as-a-service-baas-open-banking) · [BASE](#term-base) · [BEFORE\_PROCESSING](#term-before-processing) · [BIC](#term-iso-4217-iban-and-bic) · [Bilateral](#term-bilateral-and-multilateral-netting) · [Bill presentment](#term-bill-presentment-and-aggregator) · [Biller](#term-payer-and-payee) · [BNPL](#term-installment-and-bnpl) · [Booking date](#term-booking-date-value-date) · [Bounded context](#term-domain-driven-design-ddd-bounded-context-ubiquitous-language) · [business rejection](#term-technical-error-and-business-rejection)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-c"></a>
### C

[camt](#term-pain-pacs-and-camt) · [Capability](#term-capability) · [capture](#term-hold-and-capture) · [Causation ID](#term-correlation-id-causation-id) · [Causation identifier](#term-correlation-id-causation-id) · [CBDC](#term-cbdc) · [CDD](#term-customer-due-diligence-cdd-enhanced-due-diligence-edd) · [Central bank](#term-central-bank) · [Central bank reserves](#term-central-bank-reserves) · [CFT](#term-counter-financing-of-terrorism-cft-financial-intelligence-unit-fiu) · [channel](#term-instrument-channel-and-rail) · [chargeback](#term-dispute-and-chargeback) · [Chart of accounts](#term-chart-of-accounts-trial-balance) · [CI/CD](#term-ci-cd-and-testcontainers) · [Circuit breaker](#term-circuit-breaker) · [Clearing](#term-clearing) · [Clearing account](#term-suspense-account-clearing-account-transit-account) · [Commercial bank](#term-commercial-bank) · [Commercial bank money](#term-commercial-bank-money) · [commission](#term-split-commission-and-payable) · [Compensating transaction](#term-saga-pattern-compensating-transaction) · [compensation](#term-reversal-and-compensation) · [COMPLETED](#term-completed-and-rejected) · [Composite account identity](#term-composite-account-identity) · [conditional release](#term-escrow-and-conditional-release) · [conformance](#term-assertion-and-conformance) · [Consumer-driven contract testing](#term-consumer-driven-contract-testing) · [Contra account](#term-contra-account) · [Contract-first development](#term-contract-first-development) · [correlation ID](#term-transaction-id-and-correlation-id) · [Correlation ID](#term-correlation-id-causation-id) · [Correlation identifier](#term-correlation-id-causation-id) · [Correspondent bank](#term-correspondent-bank-nostro-and-vostro) · [Counter-financing of terrorism (CFT)](#term-counter-financing-of-terrorism-cft-financial-intelligence-unit-fiu) · [CQRS](#term-event-sourcing-cqrs) · [CREATED](#term-created-accepted-in-progress) · [credit](#term-debit-and-credit) · [Credit limit](#term-overdraft-credit-limit) · [currency](#term-money-and-currency) · [Custodian](#term-custodian) · [Customer due diligence (CDD)](#term-customer-due-diligence-cdd-enhanced-due-diligence-edd)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-d"></a>
### D

[Data transfer object (DTO)](#term-repository-data-transfer-object-dto) · [Database transaction](#term-database-transaction-and-financial-transaction) · [DDD](#term-domain-driven-design-ddd-bounded-context-ubiquitous-language) · [Dead-letter queue (DLQ)](#term-dead-letter-queue-dlq) · [Deadlock](#term-race-condition-deadlock) · [Debit](#term-debit-and-credit) · [deduplication](#term-webhook-and-deduplication) · [Deferred net settlement](#term-deferred-net-settlement) · [delta](#term-opening-balance-and-delta) · [Demo](#term-demo-live-and-offline) · [Dependency inversion](#term-dependency-inversion-hexagonal-architecture-ports-and-adapters) · [determinism](#term-fixture-seed-and-determinism) · [Digital asset](#term-digital-asset-and-stablecoin) · [Digital bank](#term-digital-bank-neobank) · [Digital signature](#term-hmac-digital-signature) · [directory](#term-registry-and-directory) · [Dispense outcomes](#term-dispense-outcomes) · [Dispute](#term-dispute-and-chargeback) · [Distributed tracing](#term-distributed-tracing-span) · [DLQ](#term-dead-letter-queue-dlq) · [Domain event](#term-domain-event-integration-event) · [Domain service](#term-domain-service-application-service) · [Domain-driven design (DDD)](#term-domain-driven-design-ddd-bounded-context-ubiquitous-language) · [Double entry](#term-double-entry) · [DTO](#term-repository-data-transfer-object-dto) · [dunning](#term-recurring-collection-and-dunning)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-e"></a>
### E

[E-money](#term-e-money) · [EDD](#term-customer-due-diligence-cdd-enhanced-due-diligence-edd) · [EMI](#term-psp-pso-and-emi) · [Encryption](#term-tokenization-masking-encryption) · [Enhanced due diligence (EDD)](#term-customer-due-diligence-cdd-enhanced-due-diligence-edd) · [Entity](#term-entity-value-object) · [Equity](#term-assets-liabilities-equity) · [Escrow](#term-escrow-and-conditional-release) · [event inbox](#term-outbox-and-event-inbox) · [Event sourcing](#term-event-sourcing-cqrs) · [Eventual consistency](#term-strong-consistency-eventual-consistency) · [Exactly-once processing semantics](#term-exactly-once-processing-semantics) · [Exchange company](#term-exchange-company) · [Expenses](#term-revenue-expenses) · [expiry](#term-void-and-expiry) · [Exponential backoff](#term-retry-policy-exponential-backoff-jitter)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-f"></a>
### F

[Fault injection](#term-fault-injection) · [final capture](#term-partial-and-final-capture) · [finality](#term-settlement-and-finality) · [Financial intelligence unit (FIU)](#term-counter-financing-of-terrorism-cft-financial-intelligence-unit-fiu) · [financial transaction](#term-database-transaction-and-financial-transaction) · [FIU](#term-counter-financing-of-terrorism-cft-financial-intelligence-unit-fiu) · [Fixture](#term-fixture-seed-and-determinism) · [Flyway](#term-jpa-hibernate-and-flyway) · [Fulfilment](#term-fulfilment) · [FX](#term-fx-and-pvp)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-g"></a>
### G

[G2P](#term-p2p-p2m-b2b-and-g2p) · [Gateway](#term-gateway-processor-and-switch) · [General ledger (GL)](#term-general-ledger-gl-subledger) · [GL](#term-general-ledger-gl-subledger) · [gridlock](#term-queue-and-gridlock) · [Gross settlement](#term-gross-settlement-and-rtgs)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-h"></a>
### H

[Hardware security module (HSM)](#term-hardware-security-module-hsm) · [Hexagonal architecture](#term-dependency-inversion-hexagonal-architecture-ports-and-adapters) · [Hibernate](#term-jpa-hibernate-and-flyway) · [HMAC](#term-hmac-digital-signature) · [Hold](#term-hold-and-capture) · [HSM](#term-hardware-security-module-hsm)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-i"></a>
### I

[IBAN](#term-iso-4217-iban-and-bic) · [IBFT](#term-1link-1bill-and-ibft) · [Idempotency key](#term-idempotency-key) · [IN\_PROGRESS](#term-created-accepted-in-progress) · [Installment](#term-installment-and-bnpl) · [Institution](#term-institution-and-participant) · [Instrument](#term-instrument-channel-and-rail) · [Integration event](#term-domain-event-integration-event) · [interbank](#term-on-us-and-interbank) · [interchange](#term-mdr-interchange-and-scheme-fees) · [Invariant](#term-invariant) · [Investment bank](#term-investment-bank) · [invoice](#term-order-and-invoice) · [ISO 20022](#term-iso-8583-and-iso-20022) · [ISO 4217](#term-iso-4217-iban-and-bic) · [ISO 8583](#term-iso-8583-and-iso-20022) · [Isolation levels](#term-isolation-levels-serializable-transactions) · [Issuer](#term-issuer-and-acquirer)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-j"></a>
### J

[Jitter](#term-retry-policy-exponential-backoff-jitter) · [journal entry](#term-ledger-journal-entry-and-posting) · [JPA](#term-jpa-hibernate-and-flyway) · [JSON](#term-xml-yaml-json) · [JWT](#term-oauth-2-0-openid-connect-oidc-jwt)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-k"></a>
### K

[KYC](#term-kyc-aml-and-pci-dss)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-l"></a>
### L

[Least privilege](#term-rate-limiting-least-privilege) · [Ledger](#term-ledger-journal-entry-and-posting) · [Leg](#term-leg) · [Liabilities](#term-assets-liabilities-equity) · [Liquidity](#term-liquidity-and-prefunding) · [Live](#term-demo-live-and-offline)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-m"></a>
### M

[Mandate](#term-mandate-and-request-to-pay) · [Masking](#term-tokenization-masking-encryption) · [MDR](#term-mdr-interchange-and-scheme-fees) · [Merchant](#term-payer-and-payee) · [Microfinance bank](#term-microfinance-bank) · [Modular monolith](#term-modular-monolith-and-spring-modulith) · [Money](#term-money-and-currency) · [Money transfer operator (MTO)](#term-money-transfer-operator-mto-remittance) · [mTLS](#term-mutual-tls-mtls) · [MTO](#term-money-transfer-operator-mto-remittance) · [multilateral netting](#term-bilateral-and-multilateral-netting) · [Mutation testing](#term-mutation-testing-regression-testing) · [Mutual TLS (mTLS)](#term-mutual-tls-mtls)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-n"></a>
### N

[Neobank](#term-digital-bank-neobank) · [Netting](#term-bilateral-and-multilateral-netting) · [NFC](#term-pos-qr-and-nfc) · [NFR](#term-non-functional-requirement-nfr-acceptance-criteria) · [Non-functional requirement (NFR)](#term-non-functional-requirement-nfr-acceptance-criteria) · [Nonce](#term-nonce-replay-protection) · [nostro](#term-correspondent-bank-nostro-and-vostro)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-o"></a>
### O

[OAuth 2.0](#term-oauth-2-0-openid-connect-oidc-jwt) · [OCC](#term-optimistic-concurrency-control-occ-optimistic-locking) · [offline](#term-demo-live-and-offline) · [OIDC](#term-oauth-2-0-openid-connect-oidc-jwt) · [On-us](#term-on-us-and-interbank) · [Open banking](#term-banking-as-a-service-baas-open-banking) · [OpenAPI](#term-api-openapi-and-sdk) · [OpenID Connect (OIDC)](#term-oauth-2-0-openid-connect-oidc-jwt) · [Opening balance](#term-opening-balance-and-delta) · [Optimistic concurrency control (OCC)](#term-optimistic-concurrency-control-occ-optimistic-locking) · [Optimistic locking](#term-optimistic-concurrency-control-occ-optimistic-locking) · [Order](#term-order-and-invoice) · [Outbox](#term-outbox-and-event-inbox) · [Overdraft](#term-overdraft-credit-limit)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-p"></a>
### P

[P2M](#term-p2p-p2m-b2b-and-g2p) · [P2P](#term-p2p-p2m-b2b-and-g2p) · [pacs](#term-pain-pacs-and-camt) · [pain](#term-pain-pacs-and-camt) · [PAN](#term-pan-token-and-3ds) · [Partial](#term-partial-and-final-capture) · [Partial dispense](#term-partial-dispense) · [participant](#term-institution-and-participant) · [participant API](#term-platform-api-and-participant-api) · [Pay-in](#term-pay-in-and-payout) · [payable](#term-split-commission-and-payable) · [payee](#term-payer-and-payee) · [Payer](#term-payer-and-payee) · [PayFac](#term-payfac-and-sub-merchant) · [payment](#term-transaction-transfer-and-payment) · [Payment intent](#term-payment-intent-and-attempt) · [payout](#term-pay-in-and-payout) · [PCI DSS](#term-kyc-aml-and-pci-dss) · [Pending action](#term-pending-action) · [PEP](#term-politically-exposed-person-pep) · [Pessimistic locking](#term-pessimistic-locking) · [Platform API](#term-platform-api-and-participant-api) · [Politically exposed person (PEP)](#term-politically-exposed-person-pep) · [Ports](#term-dependency-inversion-hexagonal-architecture-ports-and-adapters) · [POS](#term-pos-qr-and-nfc) · [PostgreSQL](#term-ci-cd-and-testcontainers) · [posting](#term-ledger-journal-entry-and-posting) · [Precision](#term-precision-and-scale) · [prefunding](#term-liquidity-and-prefunding) · [PRISM+](#term-sbp-raast-and-prism) · [processor](#term-gateway-processor-and-switch) · [Projection](#term-projection) · [Property-based testing](#term-property-based-testing) · [Provenance](#term-provenance) · [PSO](#term-psp-pso-and-emi) · [PSP](#term-psp-pso-and-emi) · [pull](#term-push-and-pull) · [Push](#term-push-and-pull) · [PvP](#term-fx-and-pvp)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-q"></a>
### Q

[QR](#term-pos-qr-and-nfc) · [Queue](#term-queue-and-gridlock)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-r"></a>
### R

[Raast](#term-sbp-raast-and-prism) · [Race condition](#term-race-condition-deadlock) · [rail](#term-instrument-channel-and-rail) · [Rate limiting](#term-rate-limiting-least-privilege) · [RBAC](#term-rbac-and-tenant-isolation) · [Reconciliation](#term-reconciliation) · [Recurring collection](#term-recurring-collection-and-dunning) · [Refund](#term-refund) · [Refundable capacity](#term-refundable-capacity) · [Registry](#term-registry-and-directory) · [Regression testing](#term-mutation-testing-regression-testing) · [REJECTED](#term-completed-and-rejected) · [Remittance](#term-money-transfer-operator-mto-remittance) · [replay](#term-retry-replay-and-resolution) · [Replay protection](#term-nonce-replay-protection) · [Repository](#term-repository-data-transfer-object-dto) · [Representment](#term-dispute-and-chargeback) · [request to pay](#term-mandate-and-request-to-pay) · [Requirements traceability matrix (RTM)](#term-requirements-traceability-matrix-rtm) · [Reserved balance](#term-reserved-balance) · [reset](#term-snapshot-restore-and-reset) · [resolution](#term-retry-replay-and-resolution) · [RESPONSE\_LOST\_AFTER\_PROCESSING](#term-response-lost-after-processing) · [restore](#term-snapshot-restore-and-reset) · [Retry](#term-retry-replay-and-resolution) · [Retry policy](#term-retry-policy-exponential-backoff-jitter) · [Revenue](#term-revenue-expenses) · [Reversal](#term-reversal-and-compensation) · [RTGS](#term-gross-settlement-and-rtgs) · [RTM](#term-requirements-traceability-matrix-rtm) · [Running balance](#term-running-balance)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-s"></a>
### S

[Saga pattern](#term-saga-pattern-compensating-transaction) · [SBP](#term-sbp-raast-and-prism) · [scale](#term-precision-and-scale) · [Scenario DSL](#term-scenario-dsl-and-replay) · [Scheme](#term-scheme) · [scheme fees](#term-mdr-interchange-and-scheme-fees) · [SDD](#term-sdlc-srs-and-sdd) · [SDK](#term-api-openapi-and-sdk) · [SDLC](#term-sdlc-srs-and-sdd) · [seed](#term-fixture-seed-and-determinism) · [Serializable transactions](#term-isolation-levels-serializable-transactions) · [Settled balance](#term-settled-balance) · [Settlement](#term-settlement-and-finality) · [Settlement bank](#term-sponsor-bank-settlement-bank) · [Simulation run](#term-simulation-run) · [Snapshot](#term-snapshot-restore-and-reset) · [Span](#term-distributed-tracing-span) · [Split](#term-split-commission-and-payable) · [Sponsor bank](#term-sponsor-bank-settlement-bank) · [Spring Modulith](#term-modular-monolith-and-spring-modulith) · [SRS](#term-sdlc-srs-and-sdd) · [stablecoin](#term-digital-asset-and-stablecoin) · [Stale IN\_PROGRESS](#term-stale-in-progress) · [state machine](#term-aggregate-and-state-machine) · [Statement](#term-statement) · [Strong consistency](#term-strong-consistency-eventual-consistency) · [sub-merchant](#term-payfac-and-sub-merchant) · [Subledger](#term-general-ledger-gl-subledger) · [Suspense account](#term-suspense-account-clearing-account-transit-account) · [SWIFT](#term-ach-and-swift) · [switch](#term-gateway-processor-and-switch)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-t"></a>
### T

[Technical error](#term-technical-error-and-business-rejection) · [tenant isolation](#term-rbac-and-tenant-isolation) · [Testcontainers](#term-ci-cd-and-testcontainers) · [token](#term-pan-token-and-3ds) · [Tokenization](#term-tokenization-masking-encryption) · [Trace](#term-trace) · [traceability](#term-adr-and-traceability) · [Transaction](#term-transaction-transfer-and-payment) · [Transaction ID](#term-transaction-id-and-correlation-id) · [transfer](#term-transaction-transfer-and-payment) · [Transit account](#term-suspense-account-clearing-account-transit-account) · [Trial balance](#term-chart-of-accounts-trial-balance) · [Two-phase commit (2PC)](#term-two-phase-commit-2pc)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-u"></a>
### U

[Ubiquitous language](#term-domain-driven-design-ddd-bounded-context-ubiquitous-language) · [UNKNOWN](#term-unknown)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-v"></a>
### V

[Value date](#term-booking-date-value-date) · [Value object](#term-entity-value-object) · [Virtual time](#term-virtual-time-and-wall-time) · [Void](#term-void-and-expiry) · [vostro](#term-correspondent-bank-nostro-and-vostro)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-w"></a>
### W

[wall time](#term-virtual-time-and-wall-time) · [Webhook](#term-webhook-and-deduplication) · [Write-off](#term-accrual-write-off)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-x"></a>
### X

[XML](#term-xml-yaml-json)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-y"></a>
### Y

[YAML](#term-xml-yaml-json)

[↑ Index](#index) · [Domains](#domains)

<a id="letter-z"></a>
### Z

[Zero-sum net positions](#term-bilateral-and-multilateral-netting)

[↑ Index](#index) · [Domains](#domains)
