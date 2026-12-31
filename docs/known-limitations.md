# Running a reliable FinSim experiment

FinSim is pre-alpha. Use synthetic participants and a private sandbox for write tests. The [Milestone 2 tracker](https://github.com/mhnuk2007/finsim/issues/300) links the evidence, acceptance criteria and current status. These notes describe constraints at the time of the review. A proposed fix or performance experiment is not a shipped guarantee.

## Choose the right environment

| Environment | Where state lives | Fresh USD sender / recipient | After one $50 lost credit reply and successful resolution |
| --- | --- | --- | --- |
| [Demo Workbench](https://finsim.mhnuk2007.tech/cockpit/?tab=workbench&mode=demo&network=sandbox) | Browser tab | 1,000 / 500 | 950 / 550 |
| [Java sample banks](quickstart.md#local-recovery) | Independent processes | 1,000 / 100 | 950 / 150 |
| [Offline scenario](scenarios/lost-credit-timeout-and-recovery.yaml) | New in-memory fixture per run | 500 / 100 | 450 / 150 |

The sender is `bank-a:ACC-1` and the recipient is `bank-b:ACC-2`. These are participant balances. The platform ledger has its own opening balances. Check the recipient immediately before and after resolution. A lost credit reply means the credit was already applied. A sum across both accounts alone cannot distinguish successful settlement from a refund.

## Reconcile participant balances with the platform

At the start of a run, record the bank balance and the platform's settled balance separately for each account and currency. For one completed payment with no other activity, [reconcile the movements](https://github.com/mhnuk2007/finsim/issues/348) using this equation.

```text
bank_now - bank_open = platform_now - platform_open = signed settled amount
```

For a USD 100 transfer the sender must move by −100 and the recipient by +100. Replaying the same request and key adds zero. Use exact decimals. During an unresolved payment, inspect the leg evidence before comparing final balances.

Each pair below is **bank-a ACC-1 / bank-b ACC-2** in USD. The test runs two processes of the same sample for each row. Java uses its default and `bank-b` profiles.

| Balance source | Fresh | After $100 and replay | Immediately after platform reset | After another $100 and replay |
| --- | --- | --- | --- | --- |
| Platform ledger | 1,000 / 250 | 900 / 350 | 1,000 / 250 | 900 / 350 |
| Java | 1,000 / 100 | 900 / 200 | 900 / 200 | 800 / 300 |
| Python | 500 / 100 | 400 / 200 | 400 / 200 | 300 / 300 |
| Node.js | 1,000 / 250 | 900 / 350 | 900 / 350 | 800 / 450 |
| Go | 500 / 100 | 400 / 200 | 400 / 200 | 300 / 300 |

For example, Java bank-b and the platform both gained $100 even though their settled balances differ by $150. A platform reset creates a new run and seeds the ledger again. It leaves the running banks and their idempotency records intact. **Record a new opening pair before the next payment.** For Java bank-b the next credit gives `300 − 200 = 350 − 250 = 100`. Restarting an external bank would erase evidence of the carry-over.

### Reproduce the comparison

From the repository root, use Bash 4+, JDK 21, Docker for Testcontainers, Node.js 22, Python 3.11+ and Go 1.22+. Leave loopback ports 19001 and 19002 free.

```bash
python3 -m venv .venv
source .venv/bin/activate
python3 -m pip install -r samples/bank-python/requirements-runtime.txt
npm --prefix samples/bank-node ci
bash scripts/reconcile-sample-banks.sh
```

The [integration test](../finsim-api/src/test/java/io/github/mhnuk2007/finsim/SampleBankReconciliationTests.java) uses the platform transfer service, a disposable PostgreSQL database and real HTTP payment legs. It reads the ledger by run ID and audits both runs. Java exposes `/sample/accounts` as a demo helper. The other three samples expose it only in the loopback test fixtures. Balance reads are outside the four required participant operations.

To inspect a private Java Compose stack manually, read `/sample/accounts` on ports 9001 and 9002 and run the following query against its PostgreSQL database at each checkpoint. Keep the run ID with the readings. Direct sample payments and conformance checks can change the bank balances independently.

```sql
SELECT a.simulation_run_id, a.institution_id, a.account_reference, a.settled_balance
FROM accounts a
JOIN simulation_state s ON s.active_run_id = a.simulation_run_id
WHERE s.lifecycle_status = 'ACTIVE'
  AND a.currency = 'USD'
  AND (a.institution_id, a.account_reference) IN (('bank-a', 'ACC-1'), ('bank-b', 'ACC-2'))
ORDER BY a.institution_id;
```

After [#473](https://github.com/mhnuk2007/finsim/pull/473) (`V16`), `simulation_state.active_run_id` identifies the **target** run while `lifecycle_status` is `RESTORE_PENDING` or `FAILED_RESTORE`. Filter on `s.lifecycle_status = 'ACTIVE'`, verify the returned `simulation_run_id` matches the expected run, and treat an empty result as an inconclusive checkpoint rather than zero balances.

## What to check in the Cockpit

- **Recovery.** The [four $100 timeout cases](quickstart.md#recovery-cases) use the standard Demo form. The table above uses the $50 credit preset. After a confirmed debit, check the destination before sending any further payment.
- **Rejected replies.** The four cases start with valid accounts and sufficient funds. Demo Mode now preserves processed debit and credit refusals (leg, reason code, and emitter) when a `RESPONSE_LOST_AFTER_PROCESSING` timeout drops the reply (`#339`), while genuine `BEFORE_PROCESSING` timeouts still return `404 LEG_NOT_FOUND`.
- **Manual review.** If the source rejects a [reversal](contract-v1.md#pending-reversals), preserve the transfer ID and trace. Repeating Resolve against the recorded refusal keeps `needsManualReview` set and issues no further refund.
- **Replay.** In Demo Mode, **Replay original request** becomes available after submission and reuses the captured request payload and idempotency key ([#302](https://github.com/mhnuk2007/finsim/issues/302) / [#509](https://github.com/mhnuk2007/finsim/pull/509)). Editing the form does not alter the captured request. Replay remains disabled in Live mode because continuity across external simulation resets cannot be guaranteed. A new key starts a separate request.
- **Presets.** In a fresh Demo tab, read the transfer state and reason. A success notification can accompany a rejection ([#303](https://github.com/mhnuk2007/finsim/issues/303)). A preset adds one fault rule and removes only that rule. It does not run while another rule targets `bank-a` or `bank-b`. The API cannot limit a rule to one run, so on a shared writable server a payment that another session sends to `bank-b` at the same moment can still use the preset's rule up, and a rule added right after the last check can still act on the preset's transfer.
- **Evidence.** Demo account balances preserve their currency and up to eight fractional digits ([#307](https://github.com/mhnuk2007/finsim/issues/307) / [#510](https://github.com/mhnuk2007/finsim/pull/510)). Trace timestamps are displayed in UTC, with simulated (`S`), wall-clock (`W`) and virtual (`V`) timestamps identified separately, and immediate and repeated resolution preserve causal event order ([#308](https://github.com/mhnuk2007/finsim/issues/308) / [#511](https://github.com/mhnuk2007/finsim/pull/511), [#316](https://github.com/mhnuk2007/finsim/issues/316) / [#529](https://github.com/mhnuk2007/finsim/pull/529)). Compare exact account balances and ordered financial effects when validating recovery. Demo Mode now records both attempts on rejected legs and compensating reversals (`#340` / `#399`), and ATM `QUERY_DISPENSE` performs and traces both reads (`#357` / `#398`), while a duplicate delivery on ordinary Java payment/ATM calls can still omit its first call from the trace ([#115](https://github.com/mhnuk2007/finsim/issues/115)).
- **Fault seeds.** The Cockpit fault form accepts only integers in plain digits within the JavaScript safe range (±9007199254740991) and rejects other values before posting, so `9007199254740993` is never silently sent as `9007199254740992`. Demo narrows a seed to its low 32 bits (`seed >>> 0`), so seeds that differ only above bit 31 produce the same random sequence. Use seeds below 2³² in Demo when distinct seeds must yield distinct runs.
- **Sharing.** A transaction URL cannot restore another tab’s Demo state ([#317](https://github.com/mhnuk2007/finsim/issues/317)). Share a fixture, seed, expected state, account deltas and revision instead.

## Integration and recovery

The following risks come from code review. Test with disposable stub banks before relying on recovery after a malformed reply or process interruption.

- The platform and direct HTTP scenario adapter check the transaction ID, direction, status and synthetic provenance on payment submissions and lookups ([#342](https://github.com/mhnuk2007/finsim/pull/342), [#358](https://github.com/mhnuk2007/finsim/issues/358)). Only a 404 with code `LEG_NOT_FOUND` and a nonblank message establishes absence. An empty lookup, unrelated 404 or malformed refusal leaves the outcome `UNKNOWN`. Resolve again when the participant can supply conclusive evidence.
- ATM dispense status queries now enforce the same contractual `404 LEG_NOT_FOUND` and identity/amount validation ([#338](https://github.com/mhnuk2007/finsim/issues/338) / [#403](https://github.com/mhnuk2007/finsim/pull/403)), and out-of-order confirmations before `QUERY_DISPENSE` are ignored without settling or compensating ([#343](https://github.com/mhnuk2007/finsim/issues/343) / [#402](https://github.com/mhnuk2007/finsim/pull/402)).
- Stale `IN_PROGRESS` transfers older than `finsim.transfer.stale-in-progress-after` (default `PT30S`) can now be atomically claimed by `POST /api/v1/transfers/{transactionId}/resolve` and checked for an existing `:settle` journal entry before contacting participants ([#306](https://github.com/mhnuk2007/finsim/issues/306) / [#407](https://github.com/mhnuk2007/finsim/pull/407)). Fresh in-flight attempts are refused, and same-key replays of stale attempts return `409 RECONCILIATION_REQUIRED`. Preserve the original run, key, transaction ID, trace and bank records when investigating; never resubmit under a new key.
- Keep the engine, seed and ordering fixed. [Legacy Java snapshots](architecture/simulation-lifecycle.md#fault-generator-replay) assume double-only draws. Browser Demo Mode has its own generator. For [overlapping rules](contract-v1.md#overlapping-fault-rules), register them in the intended order and keep the order of outbound calls fixed.
- [Snapshot restore](architecture/simulation-lifecycle.md) requires the original JVM boot. Restore and reset create new platform runs. Neither rewinds participant balances, idempotency records or ATM cassettes. Monitor retained state during long sessions ([#328](https://github.com/mhnuk2007/finsim/issues/328)).

## Scale and shared deployments

Four published local measurement studies are available:

- [Simulation lifecycle benchmark](architecture/simulation-lifecycle.md) — snapshot capture, restore and reset.
- [Payment load benchmark](architecture/payment-load.md) ([#324](https://github.com/mhnuk2007/finsim/issues/324)) — transfers, recovery and authorization capture using local in-process participant doubles (excludes external HTTP processing).
- [Capture pool study](architecture/capture-pool.md) ([#325](https://github.com/mhnuk2007/finsim/issues/325)) — database connection occupancy during authorization capture settlement (`V15`).
- [Fault-rule contention profile](architecture/fault-load.md) ([#327](https://github.com/mhnuk2007/finsim/issues/327) / [#505](https://github.com/mhnuk2007/finsim/pull/505)) — active-rule queries, monitor contention and per-attempt retry cursor checks.

Trace transaction costs still need separate measurements ([#326](https://github.com/mhnuk2007/finsim/issues/326)). Use a private stack for load tests. Review [deployment controls](../SECURITY.md) before enabling shared writes. Hosted rate limits and cleanup are tracked in [#281](https://github.com/mhnuk2007/finsim/issues/281).
