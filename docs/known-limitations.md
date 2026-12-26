# Running a reliable FinSim experiment

FinSim is pre-alpha. Use synthetic participants and a private sandbox for write tests. The [Milestone 2 tracker](https://github.com/mhnuk2007/finsim/issues/300) links the evidence, acceptance criteria and current status. These notes describe constraints at the time of the review. A proposed fix or performance experiment is not a shipped guarantee.

## Choose the right environment

| Environment | Where state lives | Fresh USD sender / recipient | After one $50 lost credit reply and successful resolution |
| --- | --- | --- | --- |
| [Demo Workbench](https://finsim.mhnuk2007.tech/cockpit/?tab=workbench&mode=demo&network=sandbox) | Browser tab | 1,000 / 500 | 950 / 550 |
| [Java sample banks](quickstart.md#local-recovery) | Independent processes | 1,000 / 100 | 950 / 150 |
| [Offline scenario](scenarios/lost-credit-timeout-and-recovery.yaml) | New in-memory fixture per run | 500 / 100 | 450 / 150 |

The sender is `bank-a:ACC-1` and the recipient is `bank-b:ACC-2`. These are participant balances. The platform ledger has its own opening balances. Check the recipient immediately before and after resolution. A lost credit reply means the credit was already applied. A sum across both accounts alone cannot distinguish successful settlement from a refund.

## What to check in the Cockpit

- **Recovery.** The [four $100 timeout cases](quickstart.md#recovery-cases) use the standard Demo form. The table above uses the $50 credit preset. After a confirmed debit, check the destination before sending any further payment.
- **Rejected replies.** The four cases start with valid accounts and sufficient funds. Demo can report a missing leg when the lost reply was itself a refusal. For example, an insufficient-funds debit can resolve to `FINSIM_TIMEOUT` instead of `AM04`. Use a participant that records rejections when testing reason codes.
- **Manual review.** If the source rejects a [reversal](contract-v1.md#pending-reversals), preserve the transfer ID and trace. Repeating Resolve against the recorded refusal keeps `needsManualReview` set and issues no further refund.
- **Replay.** Use a recorded payload and original key. Replay Key can submit a new transfer before Send or use edited fields ([#302](https://github.com/mhnuk2007/finsim/issues/302)). A new key starts a separate request.
- **Presets.** In a fresh Demo tab, read the transfer state and reason. A success notification can accompany a rejection ([#303](https://github.com/mhnuk2007/finsim/issues/303)). Avoid presets on shared writable servers because they can clear unrelated rules ([#304](https://github.com/mhnuk2007/finsim/issues/304)).
- **Evidence.** Two-decimal labels can hide a fractional change ([#307](https://github.com/mhnuk2007/finsim/issues/307)). Check exact decimal strings. Wait for the trace to load and compare event order before durations. The clocks can show different zones and immediate resolution can produce an earlier timestamp ([#308](https://github.com/mhnuk2007/finsim/issues/308), [#316](https://github.com/mhnuk2007/finsim/issues/316)). Demo Mode now records both attempts on rejected legs and compensating reversals (`#340` / `#399`), and ATM `QUERY_DISPENSE` performs and traces both reads (`#357` / `#398`), while a duplicate delivery on ordinary Java payment/ATM calls can still omit its first call from the trace ([#115](https://github.com/mhnuk2007/finsim/issues/115)).
- **Fault seeds.** The Cockpit fault form accepts only integers in the JavaScript safe range (±9007199254740991) and rejects other values before posting, so `9007199254740993` is never silently sent as `9007199254740992`. Demo narrows a seed to its low 32 bits (`seed >>> 0`), so seeds that differ only above bit 31 produce the same random sequence. Use seeds below 2³² in Demo when distinct seeds must yield distinct runs.
- **Sharing.** A transaction URL cannot restore another tab’s Demo state ([#317](https://github.com/mhnuk2007/finsim/issues/317)). Share a fixture, seed, expected state, account deltas and revision instead.

## Integration and recovery

The following risks come from code review. Test with disposable stub banks before relying on recovery after a malformed reply or process interruption.

- The platform and direct HTTP scenario adapter check the transaction ID, direction, status and synthetic provenance on payment submissions and lookups ([#342](https://github.com/mhnuk2007/finsim/pull/342), [#358](https://github.com/mhnuk2007/finsim/issues/358)). Only a 404 with code `LEG_NOT_FOUND` and a nonblank message establishes absence. An empty lookup, unrelated 404 or malformed refusal leaves the outcome `UNKNOWN`. Resolve again when the participant can supply conclusive evidence.
- ATM dispense status queries now enforce the same contractual `404 LEG_NOT_FOUND` and identity/amount validation ([#338](https://github.com/mhnuk2007/finsim/issues/338) / [#403](https://github.com/mhnuk2007/finsim/pull/403)), and out-of-order confirmations before `QUERY_DISPENSE` are ignored without settling or compensating ([#343](https://github.com/mhnuk2007/finsim/issues/343) / [#402](https://github.com/mhnuk2007/finsim/pull/402)).
- Stale `IN_PROGRESS` transfers older than `finsim.transfer.stale-in-progress-after` (default `PT30S`) can now be atomically claimed by `POST /api/v1/transfers/{transactionId}/resolve` and checked for an existing `:settle` journal entry before contacting participants ([#306](https://github.com/mhnuk2007/finsim/issues/306) / [#407](https://github.com/mhnuk2007/finsim/pull/407)). Fresh in-flight attempts are refused, and same-key replays of stale attempts return `409 RECONCILIATION_REQUIRED`. Preserve the original run, key, transaction ID, trace and bank records when investigating; never resubmit under a new key.
- Keep the engine, seed and ordering fixed. Snapshot restoration can diverge after mixed integer and double draws ([#321](https://github.com/mhnuk2007/finsim/issues/321)). Avoid overlapping rules when order matters ([#322](https://github.com/mhnuk2007/finsim/issues/322)).
- [Snapshot restore](architecture/simulation-lifecycle.md) requires the original JVM boot. Restore and reset create new platform runs. Neither rewinds participant balances, idempotency records or ATM cassettes. Monitor retained state during long sessions ([#328](https://github.com/mhnuk2007/finsim/issues/328)).

## Scale and shared deployments

The published [lifecycle benchmark](architecture/simulation-lifecycle.md) measures snapshot capture, restore and reset. Transfer throughput, authorization connection occupancy, trace costs and rule contention need separate [local measurements](https://github.com/mhnuk2007/finsim/issues/324). Use a private stack for load tests. Review [deployment controls](../SECURITY.md) before enabling shared writes. Hosted rate limits and cleanup are tracked in [#281](https://github.com/mhnuk2007/finsim/issues/281).
