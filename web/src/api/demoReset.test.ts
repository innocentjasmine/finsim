import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { getDemoAccounts, hasDemoChanges, resetDemoEngine } from "@/mocks/demoEngine";
import { createFinSimApi } from "./client";
import type { CreateTransferRequest } from "./types";

const api = createFinSimApi("demo");
const payment: CreateTransferRequest = {
  from: { institutionId: "bank-a", accountReference: "ACC-1" },
  to: { institutionId: "bank-b", accountReference: "ACC-2" },
  money: { amount: "100.00", currency: "USD" },
  reference: "RESET",
};
const bankC = {
  id: "bank-c",
  name: "Bank C",
  type: "BANK" as const,
  baseUrl: "http://localhost:9003",
  capabilities: ["ACCOUNT_DEBIT" as const],
};

async function snapshot() {
  const read = Promise.all([
    api.listTransfers(),
    api.listFaults(),
    api.listInstitutions(),
    api.listNetworks(),
    api.getClock(),
  ]);
  await vi.runAllTimersAsync();
  return { reads: await read, accounts: getDemoAccounts() };
}

async function settle<T>(call: Promise<T>): Promise<T> {
  const settled = call.then(
    (value) => () => value,
    (error: unknown) => () => {
      throw error;
    },
  );
  await vi.runAllTimersAsync();
  return (await settled)();
}

beforeEach(() => {
  vi.useFakeTimers();
  resetDemoEngine();
});

afterEach(() => {
  vi.useRealTimers();
  resetDemoEngine();
});

describe("Demo changes queued before a reset (#354)", () => {
  // Each change is valid both before and after the reset, so only the reset can stop it.
  it.each<[string, () => Promise<unknown>]>([
    ["createTransfer", () => api.createTransfer("sandbox", "reset-key-1", payment)],
    ["addFault", () => api.addFault({ target: "bank-b", type: "TIMEOUT", times: 1 })],
    ["clearFaults", () => api.clearFaults()],
    ["registerInstitution", () => api.registerInstitution(bankC)],
    ["advanceClock", () => api.advanceClock({ advanceBy: "PT1H" })],
  ])("drops %s", async (_name, change) => {
    const fresh = await snapshot();

    const queued = change();
    resetDemoEngine();

    await expect(settle(queued)).rejects.toMatchObject({ status: 409, code: "DEMO_RESET" });
    expect(await snapshot()).toEqual(fresh);
    expect(hasDemoChanges()).toBe(false);

    await settle(change());
    expect(hasDemoChanges()).toBe(true);
  });

  it("drops changes to a payment, a fault rule and a member of the old session", async () => {
    await settle(api.addFault({ target: "bank-b", type: "TIMEOUT", times: 1 }));
    const [rule] = await settle(api.listFaults());
    const unknown = await settle(api.createTransfer("sandbox", "reset-key-2", payment));
    expect(unknown.state).toBe("UNKNOWN");
    await settle(api.registerInstitution(bankC));

    const queued = [
      api.resolveTransfer(unknown.transactionId),
      api.deleteFault(rule?.faultId ?? "fault-1"),
      api.addNetworkMember("sandbox", "bank-c"),
    ];
    resetDemoEngine();

    const results = await settle(Promise.allSettled(queued));
    expect(results.map((r) => r.status === "rejected" && r.reason.code)).toEqual([
      "DEMO_RESET",
      "DEMO_RESET",
      "DEMO_RESET",
    ]);
  });

  it("answers a read queued before the reset from the new state", async () => {
    await settle(api.createTransfer("sandbox", "reset-key-3", payment));

    const queued = api.listTransfers();
    resetDemoEngine();

    expect((await settle(queued)).items).toEqual([]);
  });

  it("does not count a refused change as something to lose", async () => {
    await expect(
      settle(api.createTransfer("sandbox", "short", payment)),
    ).rejects.toMatchObject({ code: "MISSING_IDEMPOTENCY_KEY" });
    expect(hasDemoChanges()).toBe(false);
  });
});
