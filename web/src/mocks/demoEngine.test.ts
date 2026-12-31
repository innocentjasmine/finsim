import { beforeEach, describe, expect, it } from "vitest";
import sharedFixtureJson from "../../../contract/fixtures/adr0001-unknown-recovery-cases.json";
import { createFinSimApi } from "../api/client";
import {
  DemoApiError,
  demoEngine,
  getDemoAccounts,
  getDemoBalances,
  resetDemoEngine,
  setDemoPaymentPostOverride,
  setDemoStatusQueryOverride,
} from "./demoEngine";

describe("demoEngine (ADR 0001 invariants & Presets)", () => {
  beforeEach(() => {
    resetDemoEngine();
  });

  it("lists filtered transfer summaries with pagination", () => {
    const request = {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-2" },
      money: { amount: "1.00", currency: "USD" },
      reference: "HISTORY",
    };
    demoEngine.createTransfer("sandbox", "history-key-001", request);
    demoEngine.createTransfer("sandbox", "history-key-002", request);
    const page = demoEngine.listTransfers({ networkId: "sandbox", institutionId: "bank-b", limit: 1, offset: 1 });
    expect(page.total).toBe(2);
    expect(page.items).toHaveLength(1);
    expect(page.items[0]).toMatchObject({ networkId: "sandbox", state: "COMPLETED" });
    expect(page.items[0].createdAt).toBeTruthy();
    expect(page.items[0]).not.toHaveProperty("stageHistory");
    expect(demoEngine.listTransfers({ networkId: "other" }).total).toBe(0);
  });

  it("conserves total balance on a normal transfer", () => {
    const before = Object.values(getDemoBalances()).reduce((a, b) => a + b, 0);

    const tx = demoEngine.createTransfer("sandbox", "key-happy-001", {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-2" },
      money: { amount: "100.00", currency: "USD" },
      reference: "TEST-001",
    });

    expect(tx.state).toBe("COMPLETED");
    const after = Object.values(getDemoBalances()).reduce((a, b) => a + b, 0);
    expect(after).toBe(before);
    expect(getDemoBalances()["bank-a:ACC-1"]).toBe(900);
    expect(getDemoBalances()["bank-b:ACC-2"]).toBe(600);
  });

  it("moves to UNKNOWN on credit TIMEOUT, blocks retry with 409, and forward-recovers on resolve", () => {
    const before = Object.values(getDemoBalances()).reduce((a, b) => a + b, 0);

    demoEngine.addFault({ target: "bank-b", type: "TIMEOUT", times: 1, probability: 1.0 });

    const tx = demoEngine.createTransfer("sandbox", "key-timeout", {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-2" },
      money: { amount: "50.00", currency: "USD" },
      reference: "TIMEOUT-001",
    });

    expect(tx.state).toBe("UNKNOWN");
    expect(tx.pendingAction).toBe("RETRY_CREDIT");

    // Retrying while UNKNOWN must fail with 409 RECONCILIATION_REQUIRED
    try {
      demoEngine.createTransfer("sandbox", "key-timeout", {
        from: { institutionId: "bank-a", accountReference: "ACC-1" },
        to: { institutionId: "bank-b", accountReference: "ACC-2" },
        money: { amount: "50.00", currency: "USD" },
        reference: "TIMEOUT-001",
      });
      expect.unreachable("should have thrown 409");
    } catch (e) {
      expect(e).toBeInstanceOf(DemoApiError);
      expect((e as DemoApiError).status).toBe(409);
      expect((e as DemoApiError).code).toBe("RECONCILIATION_REQUIRED");
    }

    // Resolve forward-recovers the credit leg
    const resolved = demoEngine.resolveTransfer(tx.transactionId);
    expect(resolved.state).toBe("COMPLETED");
    expect(resolved.pendingAction).toBe("NONE");

    const after = Object.values(getDemoBalances()).reduce((a, b) => a + b, 0);
    expect(after).toBe(before);

    const trace = demoEngine.getTrace(tx.transactionId);
    expect(trace.events.some((e) => e.kind === "FAULT_INJECTED")).toBe(true);
    expect(trace.events.some((e) => e.stage === "RESOLUTION")).toBe(true);
  });

  it("preset: duplicate delivery executes two outbound credit calls but only increases balance once", () => {
    const beforeAcc2 = getDemoBalances()["bank-b:ACC-2"];

    demoEngine.addFault({
      target: "bank-b",
      type: "DUPLICATE_DELIVERY",
      times: 1,
      probability: 1.0,
    });

    const tx = demoEngine.createTransfer("sandbox", "key-dup-001", {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-2" },
      money: { amount: "25.00", currency: "USD" },
      reference: "DUP-DELIVERY",
    });

    expect(tx.state).toBe("COMPLETED");
    expect(getDemoBalances()["bank-b:ACC-2"]).toBe(beforeAcc2 + 25);

    const trace = demoEngine.getTrace(tx.transactionId);
    const creditCalls = trace.events.filter(
      (e) => e.kind === "OUTBOUND_CALL" && e.stage === "CREDIT_LEG",
    );
    expect(creditCalls.length).toBe(2);
    expect(creditCalls[1].response).toMatchObject({ idempotentReplay: true });
  });

  it("replay key: returns 200 OK on COMPLETED transfer with same idempotency key", () => {
    const req = {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-2" },
      money: { amount: "100.00", currency: "USD" },
      reference: "REPLAY-OK",
    };
    const first = demoEngine.createTransferWithStatus("sandbox", "key-replay-ok", req);
    expect(first.transfer.state).toBe("COMPLETED");
    expect(first.status).toBe(201);
    expect(first.replayed).toBe(false);

    // Replay with identical key and body returns original transfer with 200 / replayed=true
    const second = demoEngine.createTransferWithStatus("sandbox", "key-replay-ok", req);
    expect(second.transfer.transactionId).toBe(first.transfer.transactionId);
    expect(second.transfer.state).toBe("COMPLETED");
    expect(second.status).toBe(200);
    expect(second.replayed).toBe(true);
  });

  it("api client: checkHealth returns true in demo mode", async () => {
    const api = createFinSimApi("demo");
    const ok = await api.checkHealth();
    expect(ok).toBe(true);
  });

  it("stage-targeted CREDIT fault only intercepts credit leg and leaves debit leg untouched", () => {
    demoEngine.addFault({
      target: "bank-a",
      type: "TIMEOUT",
      stage: "CREDIT",
      times: 1,
      probability: 1.0,
    });

    // bank-a is SOURCE here (DEBIT leg), so stage=CREDIT must not intercept!
    const tx = demoEngine.createTransfer("sandbox", "key-stage-skip", {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-2" },
      money: { amount: "40.00", currency: "USD" },
      reference: "STAGE-SKIP",
    });

    expect(tx.state).toBe("COMPLETED");
    // Rule remains unfired until bank-a is destination on CREDIT leg
    expect(demoEngine.listFaults()).toHaveLength(1);

    const txDest = demoEngine.createTransfer("sandbox", "key-stage-hit", {
      from: { institutionId: "bank-b", accountReference: "ACC-1" },
      to: { institutionId: "bank-a", accountReference: "ACC-2" },
      money: { amount: "40.00", currency: "USD" },
      reference: "STAGE-HIT",
    });

    expect(txDest.state).toBe("UNKNOWN");
    expect(txDest.currentStage).toBe("CREDIT_LEG");
    expect(demoEngine.listFaults()).toHaveLength(0);
  });

  it("RESPONSE_LOST_AFTER_PROCESSING on CREDIT applies balance before UNKNOWN and resolves without double-crediting", () => {
    const beforeTotal = Object.values(getDemoBalances()).reduce((a, b) => a + b, 0);
    const beforeAcc2 = getDemoBalances()["bank-b:ACC-2"];

    demoEngine.addFault({
      target: "bank-b",
      type: "TIMEOUT",
      stage: "CREDIT",
      behavior: "RESPONSE_LOST_AFTER_PROCESSING",
      times: 1,
      probability: 1.0,
    });

    const tx = demoEngine.createTransfer("sandbox", "key-lost-ack-credit", {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-2" },
      money: { amount: "50.00", currency: "USD" },
      reference: "LOST-ACK-CREDIT",
    });

    expect(tx.state).toBe("UNKNOWN");
    expect(tx.pendingAction).toBe("RETRY_CREDIT");
    // Credit was already applied at participant before response was lost
    expect(getDemoBalances()["bank-b:ACC-2"]).toBe(beforeAcc2 + 50);

    const resolved = demoEngine.resolveTransfer(tx.transactionId);
    expect(resolved.state).toBe("COMPLETED");
    // Resolving must NOT double-credit bank-b:ACC-2
    expect(getDemoBalances()["bank-b:ACC-2"]).toBe(beforeAcc2 + 50);
    expect(Object.values(getDemoBalances()).reduce((a, b) => a + b, 0)).toBe(beforeTotal);

    const trace = demoEngine.getTrace(tx.transactionId);
    expect(trace.events.every((e) => Boolean(e.at) && Boolean(e.virtualAt))).toBe(true);
  });

  it("validates unsupported stages and non-TIMEOUT RESPONSE_LOST_AFTER_PROCESSING rules", () => {
    expect(() =>
      demoEngine.addFault({
        target: "bank-b",
        type: "DELAY",
        delayMs: 100,
        behavior: "RESPONSE_LOST_AFTER_PROCESSING",
      }),
    ).toThrow(DemoApiError);

    expect(() =>
      demoEngine.addFault({
        target: "bank-b",
        type: "TIMEOUT",
        stage: "STATUS_QUERY" as unknown as "CREDIT",
      }),
    ).toThrow(DemoApiError);
  });

  it("canonical CREDIT matches RESOLVE_CREDIT when times > 1 while concrete CREDIT_DESTINATION stays exact", () => {
    demoEngine.addFault({
      target: "bank-b",
      type: "TIMEOUT",
      stage: "CREDIT",
      times: 2,
      probability: 1.0,
    });

    const tx = demoEngine.createTransfer("sandbox", "key-alias-credit", {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-2" },
      money: { amount: "20.00", currency: "USD" },
      reference: "ALIAS-CREDIT",
    });
    expect(tx.state).toBe("UNKNOWN");

    // Second invocation hits RESOLVE_CREDIT alias of canonical CREDIT, so it stays UNKNOWN
    const stillUnknown = demoEngine.resolveTransfer(tx.transactionId);
    expect(stillUnknown.state).toBe("UNKNOWN");
    expect(demoEngine.listFaults()).toHaveLength(0);

    // Concrete stage CREDIT_DESTINATION (times=2) only intercepts CREDIT_DESTINATION, not RESOLVE_CREDIT
    resetDemoEngine();
    demoEngine.addFault({
      target: "bank-b",
      type: "TIMEOUT",
      stage: "CREDIT_DESTINATION",
      times: 2,
      probability: 1.0,
    });
    const tx2 = demoEngine.createTransfer("sandbox", "key-exact-dest", {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-2" },
      money: { amount: "20.00", currency: "USD" },
      reference: "EXACT-DEST",
    });
    expect(tx2.state).toBe("UNKNOWN");
    const recovered = demoEngine.resolveTransfer(tx2.transactionId);
    expect(recovered.state).toBe("COMPLETED");
    expect(demoEngine.listFaults()).toHaveLength(1);
  });

  it("canonical REVERSAL matches RESOLVE_REVERSAL during reversal execution and does not block DEBIT status query", () => {
    demoEngine.addFault({
      target: "bank-a",
      type: "TIMEOUT",
      stage: "DEBIT_SOURCE",
      times: 1,
      probability: 1.0,
    });
    demoEngine.addFault({
      target: "bank-a",
      type: "TIMEOUT",
      stage: "REVERSAL",
      times: 1,
      probability: 1.0,
    });

    // DEBIT_SOURCE BEFORE_PROCESSING times out -> resolveTransfer queries DEBIT (404) without
    // consuming RESOLVE_REVERSAL, then finalizes REJECTED (FINSIM_TIMEOUT).
    const txDebit = demoEngine.createTransfer("sandbox", "key-debit-no-rev", {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-2" },
      money: { amount: "30.00", currency: "USD" },
      reference: "DEBIT-404-NO-REV",
    });
    expect(txDebit.state).toBe("UNKNOWN");
    const debitResolved = demoEngine.resolveTransfer(txDebit.transactionId);
    expect(debitResolved.state).toBe("REJECTED");
    expect(debitResolved.reasonCode).toBe("FINSIM_TIMEOUT");
    // REVERSAL fault must still be unconsumed because no reversal ran
    expect(demoEngine.listFaults()).toHaveLength(1);

    // Trigger an actual reversal during resolve (CREDIT timeout -> destination ACC-CLOSED AC04)
    demoEngine.addFault({
      target: "bank-b",
      type: "TIMEOUT",
      stage: "CREDIT",
      times: 1,
      probability: 1.0,
    });
    const txRev = demoEngine.createTransfer("sandbox", "key-alias-reversal", {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-CLOSED" },
      money: { amount: "30.00", currency: "USD" },
      reference: "ALIAS-REVERSAL",
    });
    expect(txRev.state).toBe("UNKNOWN");
    expect(getDemoBalances()["bank-a:ACC-1"]).toBe(970);

    // First resolve hits canonical REVERSAL -> RESOLVE_REVERSAL alias and stays UNKNOWN (REVERSE_DEBIT)
    const stillUnknown = demoEngine.resolveTransfer(txRev.transactionId);
    expect(stillUnknown.state).toBe("UNKNOWN");
    expect(stillUnknown.pendingAction).toBe("REVERSE_DEBIT");
    expect(demoEngine.listFaults()).toHaveLength(0);

    // Second resolve queries reversal status (404), resends reversal, and refunds once
    const rejected = demoEngine.resolveTransfer(txRev.transactionId);
    expect(rejected.state).toBe("REJECTED");
    expect(rejected.reasonCode).toBe("AC04");
    expect(rejected.emittedBy).toBe("DESTINATION");
    expect(getDemoBalances()["bank-a:ACC-1"]).toBe(1000);
  });

  it("advances virtual clock via advanceBy/advanceTo, enforces validation, and resets cleanly", () => {
    const initial = demoEngine.getClock();
    expect(initial.virtualNow).toBe("2026-01-01T00:00:00.000Z");
    expect(initial.baseline).toBe("2026-01-01T00:00:00.000Z");
    expect(initial.pendingEvents).toBe(0);
    expect(initial.controlEnabled).toBe(true);

    const adv1 = demoEngine.advanceClock({ advanceBy: "PT1H" });
    expect(adv1.previousVirtualTime).toBe("2026-01-01T00:00:00.000Z");
    expect(adv1.virtualNow).toBe("2026-01-01T01:00:00.000Z");

    const adv2 = demoEngine.advanceClock({ advanceTo: "2026-01-02T00:00:00Z" });
    expect(adv2.previousVirtualTime).toBe("2026-01-01T01:00:00.000Z");
    expect(adv2.virtualNow).toBe("2026-01-02T00:00:00.000Z");

    // Rejects both, neither, zero duration, and backward advanceTo
    // @ts-expect-error neither field
    expect(() => demoEngine.advanceClock({})).toThrowError(DemoApiError);
    expect(() =>
      // @ts-expect-error both fields
      demoEngine.advanceClock({ advanceBy: "PT1H", advanceTo: "2026-01-03T00:00:00Z" }),
    ).toThrowError(DemoApiError);
    expect(() => demoEngine.advanceClock({ advanceBy: "PT0S" })).toThrowError(DemoApiError);
    expect(() =>
      demoEngine.advanceClock({ advanceTo: "2026-01-01T00:30:00Z" }),
    ).toThrowError(DemoApiError);

    resetDemoEngine();
    expect(demoEngine.getClock().virtualNow).toBe("2026-01-01T00:00:00.000Z");
  });

  it("clears all faults atomically and idempotently via clearFaults()", () => {
    demoEngine.addFault({ target: "bank-a", type: "TIMEOUT", times: 1 });
    demoEngine.addFault({ target: "bank-b", type: "DELAY", delayMs: 50 });
    expect(demoEngine.listFaults()).toHaveLength(2);

    demoEngine.clearFaults();
    expect(demoEngine.listFaults()).toHaveLength(0);

    // Idempotent when already empty
    demoEngine.clearFaults();
    expect(demoEngine.listFaults()).toHaveLength(0);
  });

  it("enforces Idempotency-Key bounds (400 MISSING_IDEMPOTENCY_KEY) and numerical replay matching", () => {
    const req = {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-2" },
      money: { amount: "100", currency: "USD" },
      reference: "NUM-MATCH",
    };

    for (const badKey of ["", "   ", "short", "k".repeat(129)]) {
      expect(() => demoEngine.createTransfer("sandbox", badKey, req)).toThrowError(
        expect.objectContaining({ status: 400, code: "MISSING_IDEMPOTENCY_KEY" }),
      );
    }

    const first = demoEngine.createTransfer("sandbox", "key-num-match-01", req);
    const replay = demoEngine.createTransfer("sandbox", "key-num-match-01", {
      ...req,
      money: { amount: "100.00000000", currency: "USD" },
    });
    expect(replay.transactionId).toBe(first.transactionId);

    expect(() =>
      demoEngine.createTransfer("sandbox", "key-num-match-01", {
        ...req,
        money: { amount: "100.01", currency: "USD" },
      }),
    ).toThrowError(expect.objectContaining({ status: 409, code: "IDEMPOTENCY_CONFLICT" }));
  });

  it("enforces ^\\d+(\\.\\d{1,8})?$ validation, NUMERIC(22, 8) precision/bounds, currency format, and same-account rejection", () => {
    const invalidPayloads = [
      { amount: "Infinity", currency: "USD", desc: "Infinity" },
      { amount: "-Infinity", currency: "USD", desc: "-Infinity" },
      { amount: "NaN", currency: "USD", desc: "NaN" },
      { amount: "1e309", currency: "USD", desc: "scientific overflow" },
      { amount: "1e5", currency: "USD", desc: "scientific notation" },
      { amount: "-10.00", currency: "USD", desc: "negative" },
      { amount: "0", currency: "USD", desc: "zero" },
      { amount: "0.00000000", currency: "USD", desc: "zero 8 decimals" },
      { amount: "10.123456789", currency: "USD", desc: "scale > 8" },
      { amount: " 10.00", currency: "USD", desc: "leading space" },
      { amount: ".50", currency: "USD", desc: "missing leading digit" },
      { amount: "100000000000000", currency: "USD", desc: "exceeds 14 integer digits" },
      { amount: "10.00", currency: "usd", desc: "lowercase currency" },
      { amount: "10.00", currency: "US", desc: "2-letter currency" },
    ];

    invalidPayloads.forEach((p, idx) => {
      expect(
        () =>
          demoEngine.createTransfer("sandbox", `key-invalid-${String(idx).padStart(3, "0")}`, {
            from: { institutionId: "bank-a", accountReference: "ACC-1" },
            to: { institutionId: "bank-b", accountReference: "ACC-2" },
            money: { amount: p.amount, currency: p.currency },
            reference: `BAD-${p.desc}`,
          }),
        p.desc,
      ).toThrowError(expect.objectContaining({ status: 400, code: "INVALID_REQUEST" }));
    });

    // Balances must remain uncorrupted
    expect(getDemoBalances()["bank-a:ACC-1"]).toBe(1000);
    expect(getDemoBalances()["bank-b:ACC-2"]).toBe(500);

    // Same-account transfer is rejected with 400 INVALID_REQUEST
    expect(() =>
      demoEngine.createTransfer("sandbox", "key-same-account-01", {
        from: { institutionId: "bank-a", accountReference: "ACC-1" },
        to: { institutionId: "bank-a", accountReference: "ACC-1" },
        money: { amount: "10.00", currency: "USD" },
        reference: "SAME-ACC",
      }),
    ).toThrowError(expect.objectContaining({ status: 400, code: "INVALID_REQUEST" }));

    // Identifier length > 64 and blank / > 140 reference are rejected
    expect(() =>
      demoEngine.createTransfer("sandbox", "key-long-id-0001", {
        from: { institutionId: "bank-a", accountReference: "A".repeat(65) },
        to: { institutionId: "bank-b", accountReference: "ACC-2" },
        money: { amount: "10.00", currency: "USD" },
        reference: "LONG-ID",
      }),
    ).toThrowError(expect.objectContaining({ status: 400, code: "INVALID_REQUEST" }));

    expect(() =>
      demoEngine.createTransfer("sandbox", "key-long-ref-001", {
        from: { institutionId: "bank-a", accountReference: "ACC-1" },
        to: { institutionId: "bank-b", accountReference: "ACC-2" },
        money: { amount: "10.00", currency: "USD" },
        reference: "R".repeat(141),
      }),
    ).toThrowError(expect.objectContaining({ status: 400, code: "INVALID_REQUEST" }));

    // 8-decimal precision is preserved without rounding sub-cent amounts to 0.00
    const microTx = demoEngine.createTransfer("sandbox", "key-micro-000001", {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-2" },
      money: { amount: "0.00000001", currency: "USD" },
      reference: "MICRO-SATOSHI",
    });
    expect(microTx.state).toBe("COMPLETED");
    expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("999.99999999");
    expect(getDemoAccounts()["bank-b:ACC-2"].balance).toBe("500.00000001");
  });

  it("rejects unknown (AC01), closed (AC04), and unsupported currency (AM03) accounts on both legs and reverses destination rejections", () => {
    const initialTotal = Object.values(getDemoBalances()).reduce((a, b) => a + b, 0);

    // 1. Source unknown account -> AC01
    const srcUnknown = demoEngine.createTransfer("sandbox", "key-src-ac01-001", {
      from: { institutionId: "bank-a", accountReference: "DOES-NOT-EXIST" },
      to: { institutionId: "bank-b", accountReference: "ACC-2" },
      money: { amount: "25.00", currency: "USD" },
      reference: "SRC-AC01",
    });
    expect(srcUnknown.state).toBe("REJECTED");
    expect(srcUnknown.reasonCode).toBe("AC01");
    expect(srcUnknown.emittedBy).toBe("SOURCE");

    // 2. Destination unknown account -> debits source then reverses -> AC01 DESTINATION
    const dstUnknown = demoEngine.createTransfer("sandbox", "key-dst-ac01-001", {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "DOES-NOT-EXIST" },
      money: { amount: "25.00", currency: "USD" },
      reference: "DST-AC01",
    });
    expect(dstUnknown.state).toBe("REJECTED");
    expect(dstUnknown.reasonCode).toBe("AC01");
    expect(dstUnknown.emittedBy).toBe("DESTINATION");
    expect(getDemoBalances()["bank-a:ACC-1"]).toBe(1000);

    // 3. Source closed account -> AC04
    const srcClosed = demoEngine.createTransfer("sandbox", "key-src-ac04-001", {
      from: { institutionId: "bank-a", accountReference: "ACC-CLOSED" },
      to: { institutionId: "bank-b", accountReference: "ACC-2" },
      money: { amount: "10.00", currency: "USD" },
      reference: "SRC-AC04",
    });
    expect(srcClosed.state).toBe("REJECTED");
    expect(srcClosed.reasonCode).toBe("AC04");
    expect(srcClosed.emittedBy).toBe("SOURCE");

    // 4. Destination closed account -> reverses debit -> AC04 DESTINATION
    const dstClosed = demoEngine.createTransfer("sandbox", "key-dst-ac04-001", {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-CLOSED" },
      money: { amount: "10.00", currency: "USD" },
      reference: "DST-AC04",
    });
    expect(dstClosed.state).toBe("REJECTED");
    expect(dstClosed.reasonCode).toBe("AC04");
    expect(dstClosed.emittedBy).toBe("DESTINATION");
    expect(getDemoBalances()["bank-a:ACC-1"]).toBe(1000);

    // 5. Unsupported currency on account -> AM03 (source & destination)
    const srcAm03 = demoEngine.createTransfer("sandbox", "key-src-am03-001", {
      from: { institutionId: "bank-a", accountReference: "ACC-EUR" },
      to: { institutionId: "bank-b", accountReference: "ACC-2" },
      money: { amount: "10.00", currency: "USD" },
      reference: "SRC-AM03",
    });
    expect(srcAm03.state).toBe("REJECTED");
    expect(srcAm03.reasonCode).toBe("AM03");
    expect(srcAm03.emittedBy).toBe("SOURCE");

    const dstAm03 = demoEngine.createTransfer("sandbox", "key-dst-am03-001", {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-EUR" },
      money: { amount: "10.00", currency: "USD" },
      reference: "DST-AM03",
    });
    expect(dstAm03.state).toBe("REJECTED");
    expect(dstAm03.reasonCode).toBe("AM03");
    expect(dstAm03.emittedBy).toBe("DESTINATION");

    // 6. Destination timeout followed by resolveTransfer hitting AC04 reverses debit cleanly
    demoEngine.addFault({ target: "bank-b", type: "TIMEOUT", stage: "CREDIT", times: 1 });
    const timedOutClosed = demoEngine.createTransfer("sandbox", "key-dst-timeout-ac04", {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-CLOSED" },
      money: { amount: "50.00", currency: "USD" },
      reference: "TIMEOUT-THEN-AC04",
    });
    expect(timedOutClosed.state).toBe("UNKNOWN");
    expect(getDemoBalances()["bank-a:ACC-1"]).toBe(950);

    const resolvedClosed = demoEngine.resolveTransfer(timedOutClosed.transactionId);
    expect(resolvedClosed.state).toBe("REJECTED");
    expect(resolvedClosed.reasonCode).toBe("AC04");
    expect(resolvedClosed.emittedBy).toBe("DESTINATION");
    expect(resolvedClosed.pendingAction).toBe("NONE");
    expect(getDemoBalances()["bank-a:ACC-1"]).toBe(1000);

    expect(Object.values(getDemoBalances()).reduce((a, b) => a + b, 0)).toBe(initialTotal);
  });

  it("validates network existence, membership, capabilities, network currency, and institution registration idempotency", () => {
    // Unknown network -> 404 NETWORK_NOT_FOUND
    expect(() =>
      demoEngine.createTransfer("unknown-net", "key-bad-net-0001", {
        from: { institutionId: "bank-a", accountReference: "ACC-1" },
        to: { institutionId: "bank-b", accountReference: "ACC-2" },
        money: { amount: "10.00", currency: "USD" },
        reference: "NO-NET",
      }),
    ).toThrowError(expect.objectContaining({ status: 404, code: "NETWORK_NOT_FOUND" }));

    // Network currency mismatch -> 422 ROUTING_ERROR
    expect(() =>
      demoEngine.createTransfer("sandbox", "key-bad-curr-001", {
        from: { institutionId: "bank-a", accountReference: "ACC-1" },
        to: { institutionId: "bank-b", accountReference: "ACC-2" },
        money: { amount: "10.00", currency: "EUR" },
        reference: "BAD-NET-CURR",
      }),
    ).toThrowError(expect.objectContaining({ status: 422, code: "ROUTING_ERROR" }));

    // Register institution with trailing slash & unsorted capabilities -> idempotent replay matches
    const created = demoEngine.registerInstitution({
      id: "bank-c",
      name: "Bank C",
      type: "BANK",
      baseUrl: "http://localhost:9003/",
      capabilities: ["STATUS_QUERY", "ACCOUNT_DEBIT"],
    });
    const replayed = demoEngine.registerInstitution({
      id: "bank-c",
      name: "  Bank C  ",
      type: "BANK",
      baseUrl: "http://localhost:9003",
      capabilities: ["ACCOUNT_DEBIT", "STATUS_QUERY"],
    });
    expect(replayed).toEqual(created);

    // Conflict when type or capabilities differ -> 409 INSTITUTION_ALREADY_EXISTS
    expect(() =>
      demoEngine.registerInstitution({
        id: "bank-c",
        name: "Bank C",
        type: "MERCHANT",
        baseUrl: "http://localhost:9003",
        capabilities: ["ACCOUNT_DEBIT", "STATUS_QUERY"],
      }),
    ).toThrowError(expect.objectContaining({ status: 409, code: "INSTITUTION_ALREADY_EXISTS" }));

    expect(() =>
      demoEngine.registerInstitution({
        id: "bank-c",
        name: "Bank C",
        type: "BANK",
        baseUrl: "http://localhost:9003",
        capabilities: ["ACCOUNT_DEBIT", "ACCOUNT_CREDIT"],
      }),
    ).toThrowError(expect.objectContaining({ status: 409, code: "INSTITUTION_ALREADY_EXISTS" }));

    // Registered but not yet a member of sandbox -> 422 NOT_A_MEMBER
    expect(() =>
      demoEngine.createTransfer("sandbox", "key-non-member-1", {
        from: { institutionId: "bank-a", accountReference: "ACC-1" },
        to: { institutionId: "bank-c", accountReference: "ACC-1" },
        money: { amount: "10.00", currency: "USD" },
        reference: "NOT-MEMBER",
      }),
    ).toThrowError(expect.objectContaining({ status: 422, code: "NOT_A_MEMBER" }));

    // Join sandbox, but lacks ACCOUNT_CREDIT capability -> 422 CAPABILITY_NOT_SUPPORTED
    demoEngine.addNetworkMember("sandbox", "bank-c");
    expect(() =>
      demoEngine.createTransfer("sandbox", "key-no-cap-00001", {
        from: { institutionId: "bank-a", accountReference: "ACC-1" },
        to: { institutionId: "bank-c", accountReference: "ACC-1" },
        money: { amount: "10.00", currency: "USD" },
        reference: "NO-CREDIT-CAP",
      }),
    ).toThrowError(expect.objectContaining({ status: 422, code: "CAPABILITY_NOT_SUPPORTED" }));
  });

  it("evaluates probabilistic faults deterministically when rule.seed is specified and cleans PRNG state on delete/clear/reset", () => {
    const runSeededSequence = (seed: number): string[] => {
      resetDemoEngine();
      demoEngine.addFault({
        target: "bank-b",
        type: "TIMEOUT",
        probability: 0.5,
        seed,
      });

      const states: string[] = [];
      for (let i = 0; i < 12; i++) {
        const tx = demoEngine.createTransfer("sandbox", `key-seed-${seed}-${String(i).padStart(3, "0")}`, {
          from: { institutionId: "bank-a", accountReference: "ACC-1" },
          to: { institutionId: "bank-b", accountReference: "ACC-2" },
          money: { amount: "1.00", currency: "USD" },
          reference: `SEED-${i}`,
        });
        states.push(tx.state);
      }
      return states;
    };

    const run1 = runSeededSequence(42);
    const run2 = runSeededSequence(42);
    expect(run1).toEqual(run2);
    // Non-trivial 50% trigger mix across 12 trials
    expect(run1.some((s) => s === "UNKNOWN")).toBe(true);
    expect(run1.some((s) => s === "COMPLETED")).toBe(true);

    // Seed 0 must also be deterministic (not skipped as falsy)
    expect(runSeededSequence(0)).toEqual(runSeededSequence(0));

    // Demo uses a seed's low 32 bits only, as docs/known-limitations.md says
    expect(runSeededSequence(42 + 2 ** 32)).toEqual(run1);
    expect(runSeededSequence(42 - 2 ** 32)).toEqual(run1);
    expect(runSeededSequence(43)).not.toEqual(run1);
    expect(runSeededSequence(42 + 2 ** 31)).not.toEqual(run1);

    // Deleting / clearing resets rules cleanly without leaking stale faults
    demoEngine.clearFaults();
    expect(demoEngine.listFaults()).toHaveLength(0);

    const added = demoEngine.addFault({ target: "bank-a", type: "DELAY", delayMs: 10, seed: 7 });
    demoEngine.deleteFault(added.faultId!);
    expect(demoEngine.listFaults()).toHaveLength(0);
    expect(() =>
      demoEngine.addFault({ target: "bank-a", type: "TIMEOUT", probability: 1.5 }),
    ).toThrowError(expect.objectContaining({ status: 400, code: "INVALID_REQUEST" }));
  });
});

interface SharedFourCaseFixture {
  network: string;
  transfer: {
    from: { institutionId: string; accountReference: string };
    to: { institutionId: string; accountReference: string };
    money: { amount: string; currency: string };
    reference: string;
  };
  initialBalances: Record<string, string>;
  cases: Array<{
    id: string;
    fault: {
      target: string;
      type: "TIMEOUT";
      stage: "DEBIT" | "CREDIT";
      behavior: "BEFORE_PROCESSING" | "RESPONSE_LOST_AFTER_PROCESSING";
      probability: number;
      times: number;
    };
    initialTransfer: {
      state: "UNKNOWN";
      pendingAction: "NONE" | "RETRY_CREDIT" | "REVERSE_DEBIT";
      balances: Record<string, string>;
    };
    resolve: {
      expectedStatusCalls: Array<{
        target: string;
        leg: "DEBIT" | "CREDIT";
        httpStatus: number;
        paymentStatus: string | null;
      }>;
      expectedResentCredit: boolean;
      expectedState: "COMPLETED" | "REJECTED";
      expectedPendingAction: "NONE";
      expectedReasonCode: string | null;
      expectedEmittedBy: string | null;
      expectedNeedsManualReview: boolean;
      expectedBalances: Record<string, string>;
    };
  }>;
}

describe("Issue #301: ADR 0001 shared four-case recovery fixture and resolution parity", () => {
  const sharedFixture = sharedFixtureJson as unknown as SharedFourCaseFixture;

  beforeEach(() => {
    resetDemoEngine();
  });

  it.each(sharedFixture.cases)(
    "executes shared ADR 0001 case '$id' with ordered status calls, exact balances, and replay idempotency",
    (testCase) => {
      for (const [acc, expected] of Object.entries(sharedFixture.initialBalances)) {
        expect(getDemoAccounts()[acc].balance).toBe(expected);
      }

      demoEngine.addFault({
        target: testCase.fault.target,
        type: testCase.fault.type,
        stage: testCase.fault.stage,
        behavior: testCase.fault.behavior,
        probability: testCase.fault.probability,
        times: testCase.fault.times,
      });

      const idemKey = `key-301-${testCase.id}`;
      const initial = demoEngine.createTransfer(
        sharedFixture.network,
        idemKey,
        sharedFixture.transfer,
      );

      expect(initial.state).toBe(testCase.initialTransfer.state);
      expect(initial.pendingAction).toBe(testCase.initialTransfer.pendingAction);
      for (const [acc, expected] of Object.entries(testCase.initialTransfer.balances)) {
        expect(getDemoAccounts()[acc].balance).toBe(expected);
      }

      // Retry while UNKNOWN must be blocked with 409 RECONCILIATION_REQUIRED
      expect(() =>
        demoEngine.createTransfer(sharedFixture.network, idemKey, sharedFixture.transfer),
      ).toThrowError(expect.objectContaining({ status: 409, code: "RECONCILIATION_REQUIRED" }));

      const resolved = demoEngine.resolveTransfer(initial.transactionId);
      expect(resolved.state).toBe(testCase.resolve.expectedState);
      expect(resolved.pendingAction).toBe(testCase.resolve.expectedPendingAction);
      expect(resolved.reasonCode).toBe(testCase.resolve.expectedReasonCode);
      expect(resolved.emittedBy).toBe(testCase.resolve.expectedEmittedBy);
      expect(resolved.needsManualReview).toBe(testCase.resolve.expectedNeedsManualReview);
      for (const [acc, expected] of Object.entries(testCase.resolve.expectedBalances)) {
        expect(getDemoAccounts()[acc].balance).toBe(expected);
      }

      // Verify ordered status GET calls and optional resent CREDIT key in trace
      const resolutionCalls = demoEngine
        .getTrace(initial.transactionId)
        .events.filter((e) => e.kind === "OUTBOUND_CALL" && e.stage === "RESOLUTION");
      const statusCalls = resolutionCalls.filter(
        (e) =>
          typeof e.request === "object" &&
          e.request !== null &&
          (e.request as { method?: string }).method === "GET",
      );
      expect(statusCalls).toHaveLength(testCase.resolve.expectedStatusCalls.length);
      testCase.resolve.expectedStatusCalls.forEach((expectedCall, idx) => {
        const call = statusCalls[idx];
        const req = call.request as { method: string; path: string };
        const res = call.response as { status: number; paymentStatus?: string };
        expect(call.target).toBe(expectedCall.target);
        expect(req.path).toBe(`/finsim/v1/payments/${initial.transactionId}?leg=${expectedCall.leg}`);
        expect(res.status).toBe(expectedCall.httpStatus);
        if (expectedCall.paymentStatus) {
          expect(res.paymentStatus).toBe(expectedCall.paymentStatus);
        }
      });

      const resentCreditCalls = resolutionCalls.filter(
        (e) =>
          typeof e.request === "object" &&
          e.request !== null &&
          (e.request as { leg?: string; retry?: boolean }).leg === "CREDIT" &&
          (e.request as { retry?: boolean }).retry === true,
      );
      if (testCase.resolve.expectedResentCredit) {
        expect(resentCreditCalls).toHaveLength(1);
        expect(
          (resentCreditCalls[0].request as { idempotencyKey?: string }).idempotencyKey,
        ).toBe(`${initial.transactionId}-credit`);
      } else {
        expect(resentCreditCalls).toHaveLength(0);
      }

      // Replaying the original idempotency key after resolution changes no balance
      const replayed = demoEngine.createTransfer(
        sharedFixture.network,
        idemKey,
        sharedFixture.transfer,
      );
      expect(replayed.transactionId).toBe(initial.transactionId);
      expect(replayed.state).toBe(testCase.resolve.expectedState);
      for (const [acc, expected] of Object.entries(testCase.resolve.expectedBalances)) {
        expect(getDemoAccounts()[acc].balance).toBe(expected);
      }
    },
  );

  it("handles pending (ACCEPTED) and unavailable status queries cleanly before completing on retry", () => {
    demoEngine.addFault({
      target: "bank-a",
      type: "TIMEOUT",
      stage: "DEBIT",
      behavior: "RESPONSE_LOST_AFTER_PROCESSING",
      times: 1,
    });
    const tx = demoEngine.createTransfer("sandbox", "key-301-pending-status", sharedFixture.transfer);
    expect(tx.state).toBe("UNKNOWN");
    expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("900.00");

    // 1. Unavailable DEBIT status query keeps transfer UNKNOWN and does not touch bank-b
    setDemoStatusQueryOverride("bank-a", tx.transactionId, "DEBIT", {
      kind: "UNAVAILABLE",
      once: true,
    });
    const afterUnavailDebit = demoEngine.resolveTransfer(tx.transactionId);
    expect(afterUnavailDebit.state).toBe("UNKNOWN");
    expect(getDemoAccounts()["bank-b:ACC-2"].balance).toBe("500.00");

    // 2. Pending ACCEPTED on CREDIT query keeps transfer UNKNOWN with pendingAction=RETRY_CREDIT
    setDemoStatusQueryOverride("bank-b", tx.transactionId, "CREDIT", {
      kind: "ACCEPTED",
      once: true,
    });
    const afterAcceptedCredit = demoEngine.resolveTransfer(tx.transactionId);
    expect(afterAcceptedCredit.state).toBe("UNKNOWN");
    expect(afterAcceptedCredit.pendingAction).toBe("RETRY_CREDIT");
    expect(getDemoAccounts()["bank-b:ACC-2"].balance).toBe("500.00");

    // 3. Resent CREDIT timed out (RESPONSE_LOST_AFTER_PROCESSING) preserves RETRY_CREDIT and applies credit once
    demoEngine.addFault({
      target: "bank-b",
      type: "TIMEOUT",
      stage: "RESOLVE_CREDIT",
      behavior: "RESPONSE_LOST_AFTER_PROCESSING",
      times: 1,
    });
    const afterResendTimeout = demoEngine.resolveTransfer(tx.transactionId);
    expect(afterResendTimeout.state).toBe("UNKNOWN");
    expect(afterResendTimeout.pendingAction).toBe("RETRY_CREDIT");
    expect(getDemoAccounts()["bank-b:ACC-2"].balance).toBe("600.00");

    // 4. Final resolve queries CREDIT -> 200 COMPLETED -> finishes without double-crediting
    const completed = demoEngine.resolveTransfer(tx.transactionId);
    expect(completed.state).toBe("COMPLETED");
    expect(completed.pendingAction).toBe("NONE");
    expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("900.00");
    expect(getDemoAccounts()["bank-b:ACC-2"].balance).toBe("600.00");
  });

  it("reverses a confirmed debit (lost reply) when destination explicitly refuses credit (AC04)", () => {
    demoEngine.addFault({
      target: "bank-a",
      type: "TIMEOUT",
      stage: "DEBIT",
      behavior: "RESPONSE_LOST_AFTER_PROCESSING",
      times: 1,
    });
    const tx = demoEngine.createTransfer("sandbox", "key-301-debit-lost-ac04", {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-CLOSED" },
      money: { amount: "100.00", currency: "USD" },
      reference: "DEBIT-LOST-DEST-AC04",
    });
    expect(tx.state).toBe("UNKNOWN");
    expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("900.00");

    const resolved = demoEngine.resolveTransfer(tx.transactionId);
    expect(resolved.state).toBe("REJECTED");
    expect(resolved.reasonCode).toBe("AC04");
    expect(resolved.emittedBy).toBe("DESTINATION");
    expect(resolved.pendingAction).toBe("NONE");
    expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("1000.00");
  });

  it("queries reversal leg (-rev) on REVERSE_DEBIT retry and never refunds source twice on lost reversal ACK", () => {
    // Variant A: lost reversal reply AFTER source processed refund (RESPONSE_LOST_AFTER_PROCESSING)
    demoEngine.addFault({
      target: "bank-a",
      type: "TIMEOUT",
      stage: "REVERSAL",
      behavior: "RESPONSE_LOST_AFTER_PROCESSING",
      times: 1,
    });
    const txLostRev = demoEngine.createTransfer("sandbox", "key-301-lost-rev-ack", {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-CLOSED" },
      money: { amount: "100.00", currency: "USD" },
      reference: "LOST-REV-ACK",
    });
    expect(txLostRev.state).toBe("UNKNOWN");
    expect(txLostRev.pendingAction).toBe("REVERSE_DEBIT");
    // Reversal actually ran at source before ACK was lost, so balance is already 1000.00
    expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("1000.00");

    // Retrying resolve queries <txId>-rev?leg=CREDIT -> 200 COMPLETED -> finalizes REJECTED without refunding twice
    const finalizedA = demoEngine.resolveTransfer(txLostRev.transactionId);
    expect(finalizedA.state).toBe("REJECTED");
    expect(finalizedA.reasonCode).toBe("AC04");
    expect(finalizedA.emittedBy).toBe("DESTINATION");
    expect(finalizedA.pendingAction).toBe("NONE");
    expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("1000.00");

    const revQueryCallsA = demoEngine
      .getTrace(txLostRev.transactionId)
      .events.filter(
        (e) =>
          e.kind === "OUTBOUND_CALL" &&
          e.stage === "RESOLUTION" &&
          typeof e.request === "object" &&
          e.request !== null &&
          (e.request as { method?: string; path?: string }).method === "GET" &&
          (e.request as { path?: string }).path ===
            `/finsim/v1/payments/${txLostRev.transactionId}-rev?leg=CREDIT`,
      );
    expect(revQueryCallsA).toHaveLength(1);

    // Variant B: reversal timed out BEFORE_PROCESSING, then source rejects reversal -> needsManualReview=true
    resetDemoEngine();
    demoEngine.addFault({
      target: "bank-a",
      type: "TIMEOUT",
      stage: "REVERSAL",
      behavior: "BEFORE_PROCESSING",
      times: 1,
    });
    const txRejRev = demoEngine.createTransfer("sandbox", "key-301-rev-rejected", {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-CLOSED" },
      money: { amount: "100.00", currency: "USD" },
      reference: "REV-REJECTED",
    });
    expect(txRejRev.state).toBe("UNKNOWN");
    expect(txRejRev.pendingAction).toBe("REVERSE_DEBIT");
    expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("900.00");

    setDemoPaymentPostOverride("bank-a", `${txRejRev.transactionId}-rev`, "CREDIT", {
      kind: "REJECTED",
      reasonCode: "BE04",
      once: true,
    });
    const manualReview = demoEngine.resolveTransfer(txRejRev.transactionId);
    expect(manualReview.state).toBe("UNKNOWN");
    expect(manualReview.pendingAction).toBe("REVERSE_DEBIT");
    expect(manualReview.needsManualReview).toBe(true);
    expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("900.00");

    // Calling resolveTransfer again observes the recorded definitive rejection (no resend / refund)
    const manualReviewAgain = demoEngine.resolveTransfer(txRejRev.transactionId);
    expect(manualReviewAgain.state).toBe("UNKNOWN");
    expect(manualReviewAgain.pendingAction).toBe("REVERSE_DEBIT");
    expect(manualReviewAgain.needsManualReview).toBe(true);
    expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("900.00");

    const revEvents = demoEngine.getTrace(txRejRev.transactionId).events;
    const revStatusQueries = revEvents.filter(
      (e) =>
        e.kind === "OUTBOUND_CALL" &&
        e.stage === "RESOLUTION" &&
        typeof e.request === "object" &&
        e.request !== null &&
        (e.request as { method?: string; path?: string }).method === "GET" &&
        (e.request as { path?: string }).path ===
          `/finsim/v1/payments/${txRejRev.transactionId}-rev?leg=CREDIT`,
    );
    expect(revStatusQueries).toHaveLength(2);
    expect(revStatusQueries[1].response).toMatchObject({
      status: 200,
      paymentStatus: "REJECTED",
      reasonCode: "BE04",
    });

    const revPosts = revEvents.filter(
      (e) =>
        e.kind === "OUTBOUND_CALL" &&
        typeof e.request === "object" &&
        e.request !== null &&
        (e.request as { transactionId?: string; reversalOf?: string }).transactionId ===
          `${txRejRev.transactionId}-rev` &&
        (e.request as { reversalOf?: string }).reversalOf === txRejRev.transactionId,
    );
    expect(revPosts).toHaveLength(2);
  });
});

describe("Issue #340: DUPLICATE_DELIVERY tracing for rejected legs and compensating reversals", () => {
  beforeEach(() => {
    resetDemoEngine();
  });

  const matrix: Array<{
    name: string;
    target: string;
    faultStage: "DEBIT" | "CREDIT" | "REVERSAL";
    traceStage: "DEBIT_LEG" | "CREDIT_LEG" | "REVERSAL";
    amount: string;
    destination: string;
    expectedState: "COMPLETED" | "REJECTED";
    expectedReasonCode: string | null;
    expectedStatus: "COMPLETED" | "REJECTED";
    expectedSourceBalance: string;
    expectedDestBalance: string;
    expectedOtherCounts: Record<string, number>;
  }> = [
    {
      name: "rejected debit (AM04)",
      target: "bank-a",
      faultStage: "DEBIT",
      traceStage: "DEBIT_LEG",
      amount: "1001.00",
      destination: "ACC-2",
      expectedState: "REJECTED",
      expectedReasonCode: "AM04",
      expectedStatus: "REJECTED",
      expectedSourceBalance: "1000.00",
      expectedDestBalance: "500.00",
      expectedOtherCounts: { CREDIT_LEG: 0, REVERSAL: 0 },
    },
    {
      name: "rejected credit (AC04)",
      target: "bank-b",
      faultStage: "CREDIT",
      traceStage: "CREDIT_LEG",
      amount: "100.00",
      destination: "ACC-CLOSED",
      expectedState: "REJECTED",
      expectedReasonCode: "AC04",
      expectedStatus: "REJECTED",
      expectedSourceBalance: "1000.00",
      expectedDestBalance: "0.00",
      expectedOtherCounts: { DEBIT_LEG: 1, REVERSAL: 1 },
    },
    {
      name: "compensating reversal after rejected credit (AC04)",
      target: "bank-a",
      faultStage: "REVERSAL",
      traceStage: "REVERSAL",
      amount: "100.00",
      destination: "ACC-CLOSED",
      expectedState: "REJECTED",
      expectedReasonCode: "AC04",
      expectedStatus: "COMPLETED",
      expectedSourceBalance: "1000.00",
      expectedDestBalance: "0.00",
      expectedOtherCounts: { DEBIT_LEG: 1, CREDIT_LEG: 1 },
    },
    {
      name: "completed debit",
      target: "bank-a",
      faultStage: "DEBIT",
      traceStage: "DEBIT_LEG",
      amount: "100.00",
      destination: "ACC-2",
      expectedState: "COMPLETED",
      expectedReasonCode: null,
      expectedStatus: "COMPLETED",
      expectedSourceBalance: "900.00",
      expectedDestBalance: "600.00",
      expectedOtherCounts: { CREDIT_LEG: 1, REVERSAL: 0 },
    },
    {
      name: "completed credit",
      target: "bank-b",
      faultStage: "CREDIT",
      traceStage: "CREDIT_LEG",
      amount: "100.00",
      destination: "ACC-2",
      expectedState: "COMPLETED",
      expectedReasonCode: null,
      expectedStatus: "COMPLETED",
      expectedSourceBalance: "900.00",
      expectedDestBalance: "600.00",
      expectedOtherCounts: { DEBIT_LEG: 1, REVERSAL: 0 },
    },
  ];

  it.each(matrix)(
    "records FAULT_INJECTED followed by two identical outbound calls for $name without double effects",
    (row) => {
      demoEngine.addFault({
        target: row.target,
        stage: row.faultStage,
        type: "DUPLICATE_DELIVERY",
        probability: 1,
        times: 1,
      });

      const key = `dup-340-${row.faultStage}-${row.expectedState}-${row.destination}`;
      const req = {
        from: { institutionId: "bank-a", accountReference: "ACC-1" },
        to: { institutionId: "bank-b", accountReference: row.destination },
        money: { amount: row.amount, currency: "USD" },
        reference: `DUP-${row.faultStage}`,
      };
      const tx = demoEngine.createTransfer("sandbox", key, req);

      expect(tx.state).toBe(row.expectedState);
      expect(tx.reasonCode).toBe(row.expectedReasonCode);
      expect(demoEngine.listFaults()).toHaveLength(0);
      expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe(row.expectedSourceBalance);
      expect(getDemoAccounts()[`bank-b:${row.destination}`].balance).toBe(row.expectedDestBalance);

      const { events } = demoEngine.getTrace(tx.transactionId);
      const faultIdx = events.findIndex(
        (e) => e.kind === "FAULT_INJECTED" && e.stage === row.traceStage && e.target === row.target,
      );
      expect(faultIdx).toBeGreaterThanOrEqual(0);
      expect(events.filter((e) => e.kind === "FAULT_INJECTED")).toHaveLength(1);

      const dupCalls = events
        .map((e, idx) => ({ e, idx }))
        .filter(
          ({ e }) =>
            e.kind === "OUTBOUND_CALL" && e.stage === row.traceStage && e.target === row.target,
        );
      expect(dupCalls).toHaveLength(2);
      expect(dupCalls[0].idx).toBeGreaterThan(faultIdx);
      expect(dupCalls[1].idx).toBeGreaterThan(dupCalls[0].idx);
      expect(dupCalls[1].e.request).toEqual(dupCalls[0].e.request);
      expect(Date.parse(dupCalls[1].e.at)).toBeGreaterThan(Date.parse(dupCalls[0].e.at));
      expect(Date.parse(dupCalls[1].e.virtualAt!)).toBeGreaterThan(
        Date.parse(dupCalls[0].e.virtualAt!),
      );
      expect(dupCalls[0].e.response).toMatchObject({
        status: row.expectedStatus,
        idempotentReplay: false,
      });
      expect(dupCalls[1].e.response).toMatchObject({
        status: row.expectedStatus,
        idempotentReplay: true,
      });
      if (row.expectedStatus === "REJECTED") {
        expect(dupCalls[0].e.response).toMatchObject({ reasonCode: row.expectedReasonCode });
        expect(dupCalls[1].e.response).toMatchObject({ reasonCode: row.expectedReasonCode });
      }
      if (row.traceStage === "REVERSAL") {
        expect(dupCalls[0].e.request).toMatchObject({ reversalOf: tx.transactionId });
        expect(dupCalls[1].e.request).toMatchObject({ reversalOf: tx.transactionId });
      }

      for (const [otherStage, expectedCount] of Object.entries(row.expectedOtherCounts)) {
        const count = events.filter(
          (e) => e.kind === "OUTBOUND_CALL" && e.stage === otherStage,
        ).length;
        expect(count).toBe(expectedCount);
      }

      // Replaying the original transfer key and payload adds no calls or balance changes
      const replay = demoEngine.createTransfer("sandbox", key, req);
      expect(replay.transactionId).toBe(tx.transactionId);
      expect(demoEngine.getTrace(tx.transactionId).events).toHaveLength(events.length);
      expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe(row.expectedSourceBalance);
      expect(getDemoAccounts()[`bank-b:${row.destination}`].balance).toBe(row.expectedDestBalance);
    },
  );
});

describe("Issue #339: preserve rejected leg evidence on RESPONSE_LOST_AFTER_PROCESSING", () => {
  it.each([
    {
      stage: "DEBIT",
      target: "bank-a",
      amount: "1001.00",
      to: "ACC-2",
      code: "AM04",
      emitter: "SOURCE",
      expectedDestBalance: "500.00",
      expectedReversals: 0,
    },
    {
      stage: "CREDIT",
      target: "bank-b",
      amount: "100.00",
      to: "ACC-CLOSED",
      code: "AC04",
      emitter: "DESTINATION",
      expectedDestBalance: "0.00",
      expectedReversals: 1,
    },
  ] as const)(
    "recovers the lost $stage refusal without losing reason code or duplicating legs",
    ({ stage, target, amount, to, code, emitter, expectedDestBalance, expectedReversals }) => {
      resetDemoEngine();
      demoEngine.addFault({
        target,
        stage,
        type: "TIMEOUT",
        behavior: "RESPONSE_LOST_AFTER_PROCESSING",
        probability: 1,
        times: 1,
      });
      const req = {
        from: { institutionId: "bank-a", accountReference: "ACC-1" },
        to: { institutionId: "bank-b", accountReference: to },
        money: { amount, currency: "USD" },
        reference: "LOST-REFUSAL",
      };
      const tx = demoEngine.createTransfer("sandbox", "lost-refusal-001", req);
      expect(tx.state).toBe("UNKNOWN");

      const resolved = demoEngine.resolveTransfer(tx.transactionId);
      const events = demoEngine.getTrace(tx.transactionId).events;
      const allCalls = events.filter((e) => e.kind === "OUTBOUND_CALL");
      const summarize = (e: (typeof allCalls)[number]) => {
        const reqObj = e.request as { method?: string; reversalOf?: string } | undefined;
        return {
          stage: e.stage,
          target: e.target,
          method: reqObj?.method ?? "POST",
          isReversal: reqObj?.reversalOf === tx.transactionId,
        };
      };

      if (stage === "DEBIT") {
        expect(allCalls.map(summarize)).toEqual([
          { stage: "DEBIT_LEG", target: "bank-a", method: "POST", isReversal: false },
          { stage: "RESOLUTION", target: "bank-a", method: "GET", isReversal: false },
        ]);
      } else {
        expect(allCalls.map(summarize)).toEqual([
          { stage: "DEBIT_LEG", target: "bank-a", method: "POST", isReversal: false },
          { stage: "CREDIT_LEG", target: "bank-b", method: "POST", isReversal: false },
          { stage: "RESOLUTION", target: "bank-a", method: "GET", isReversal: false },
          { stage: "RESOLUTION", target: "bank-b", method: "GET", isReversal: false },
          { stage: "REVERSAL", target: "bank-a", method: "POST", isReversal: true },
        ]);
      }
      const calls = allCalls.filter((e) => e.target === target);

      expect(calls).toHaveLength(2); // original attempt and status lookup
      expect(calls[1].response).toMatchObject({
        status: 200,
        transactionId: tx.transactionId,
        leg: stage,
        paymentStatus: "REJECTED",
        reasonCode: code,
        provenance: "SYNTHETIC",
      });
      expect(resolved).toMatchObject({
        state: "REJECTED",
        reasonCode: code,
        emittedBy: emitter,
        pendingAction: "NONE",
        needsManualReview: false,
      });

      const reversalCalls = events.filter(
        (e) =>
          e.kind === "OUTBOUND_CALL" &&
          (e.request as { reversalOf?: string } | undefined)?.reversalOf === tx.transactionId,
      );
      expect(reversalCalls).toHaveLength(expectedReversals);
      expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("1000.00");
      expect(getDemoAccounts()[`bank-b:${to}`].balance).toBe(expectedDestBalance);

      // Repeated Resolve and same-key replay cause no extra calls or balance changes
      const countAfterResolve = events.length;
      const resolvedAgain = demoEngine.resolveTransfer(tx.transactionId);
      expect(resolvedAgain).toMatchObject({ state: "REJECTED", reasonCode: code, emittedBy: emitter });
      const replay = demoEngine.createTransfer("sandbox", "lost-refusal-001", req);
      expect(replay.transactionId).toBe(tx.transactionId);
      expect(demoEngine.getTrace(tx.transactionId).events).toHaveLength(countAfterResolve);
      expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("1000.00");
      expect(getDemoAccounts()[`bank-b:${to}`].balance).toBe(expectedDestBalance);
    },
  );

  it("keeps BEFORE_PROCESSING timeouts recordless (404 LEG_NOT_FOUND)", () => {
    resetDemoEngine();
    demoEngine.addFault({
      target: "bank-a",
      stage: "DEBIT",
      type: "TIMEOUT",
      behavior: "BEFORE_PROCESSING",
      probability: 1,
      times: 1,
    });
    const tx = demoEngine.createTransfer("sandbox", "before-proc-debit", {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-2" },
      money: { amount: "1001.00", currency: "USD" },
      reference: "BEFORE-PROCESSING",
    });
    expect(tx.state).toBe("UNKNOWN");
    const resolved = demoEngine.resolveTransfer(tx.transactionId);
    const debitCalls = demoEngine
      .getTrace(tx.transactionId)
      .events.filter((e) => e.kind === "OUTBOUND_CALL");
    expect(debitCalls).toHaveLength(2);
    expect(debitCalls.map((e) => e.target)).toEqual(["bank-a", "bank-a"]);
    expect(debitCalls[1].response).toMatchObject({ status: 404, code: "LEG_NOT_FOUND" });
    expect(resolved).toMatchObject({
      state: "REJECTED",
      reasonCode: "FINSIM_TIMEOUT",
      emittedBy: "FINSIM",
    });
    expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("1000.00");
    expect(getDemoAccounts()["bank-b:ACC-2"].balance).toBe("500.00");
  });

  it("preserves a retried CREDIT refusal across RESPONSE_LOST_AFTER_PROCESSING and clears evidence on reset", () => {
    resetDemoEngine();
    demoEngine.addFault({
      target: "bank-b",
      stage: "CREDIT",
      type: "TIMEOUT",
      behavior: "BEFORE_PROCESSING",
      probability: 1,
      times: 1,
    });
    demoEngine.addFault({
      target: "bank-b",
      stage: "RESOLVE_CREDIT",
      type: "TIMEOUT",
      behavior: "RESPONSE_LOST_AFTER_PROCESSING",
      probability: 1,
      times: 1,
    });
    const req = {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-CLOSED" },
      money: { amount: "100.00", currency: "USD" },
      reference: "LOST-RETRY-REFUSAL",
    };
    const tx = demoEngine.createTransfer("sandbox", "lost-retry-refusal", req);
    expect(tx.state).toBe("UNKNOWN");
    expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("900.00");

    // First resolve: status lookup 404 -> retried CREDIT hits closed account + lost reply -> stays UNKNOWN
    const stillUnknown = demoEngine.resolveTransfer(tx.transactionId);
    expect(stillUnknown.state).toBe("UNKNOWN");
    expect(stillUnknown.pendingAction).toBe("RETRY_CREDIT");

    // Second resolve: status lookup returns preserved AC04 -> reverses debit once without resending credit
    const resolved = demoEngine.resolveTransfer(tx.transactionId);
    expect(resolved).toMatchObject({
      state: "REJECTED",
      reasonCode: "AC04",
      emittedBy: "DESTINATION",
      pendingAction: "NONE",
    });
    const destCalls = demoEngine
      .getTrace(tx.transactionId)
      .events.filter((e) => e.kind === "OUTBOUND_CALL" && e.target === "bank-b");
    expect(destCalls).toHaveLength(4); // initial timeout, 404 lookup, retry timeout, rejected lookup
    expect(destCalls[3].response).toMatchObject({
      status: 200,
      leg: "CREDIT",
      paymentStatus: "REJECTED",
      reasonCode: "AC04",
    });
    expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("1000.00");
    expect(getDemoAccounts()["bank-b:ACC-CLOSED"].balance).toBe("0.00");

    resetDemoEngine();
    expect(demoEngine.listTransfers().items).toHaveLength(0);
    expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("1000.00");

    // Reusing the same Demo transactionId after reset must not inherit prior rejected-leg evidence.
    demoEngine.addFault({
      target: "bank-b",
      stage: "CREDIT",
      type: "TIMEOUT",
      behavior: "RESPONSE_LOST_AFTER_PROCESSING",
      probability: 1,
      times: 1,
    });
    const freshTx = demoEngine.createTransfer("sandbox", "post-reset-reuse", {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-2" },
      money: { amount: "100.00", currency: "USD" },
      reference: "POST-RESET",
    });
    expect(freshTx.transactionId).toBe(tx.transactionId);
    expect(freshTx.state).toBe("UNKNOWN");

    const freshResolved = demoEngine.resolveTransfer(freshTx.transactionId);
    expect(freshResolved).toMatchObject({
      state: "COMPLETED",
      pendingAction: "NONE",
      needsManualReview: false,
    });
    expect(freshResolved.reasonCode).toBeNull();
    expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("900.00");
    expect(getDemoAccounts()["bank-b:ACC-2"].balance).toBe("600.00");
  });
});
