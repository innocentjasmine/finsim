// @vitest-environment jsdom
import { onlineManager } from "@tanstack/react-query";
import { act, cleanup, fireEvent, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { demoEngine, getDemoAccounts, listDemoTransfers, resetDemoEngine } from "@/mocks/demoEngine";
import { renderWithProviders } from "@/test/renderWithProviders";
import { App } from "./App";

vi.mock("@/features/workbench/TopologyCanvas", () => ({
  TopologyCanvas: () => <div data-testid="topology-canvas" />,
}));

const wait = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));
const button = (name: string | RegExp) => screen.getByRole("button", { name });
const click = async (name: string | RegExp, ms = 1_000) => {
  fireEvent.click(button(name));
  await wait(ms);
};
const connection = (event: "offline" | "online") => act(async () => window.dispatchEvent(new Event(event)));

/** Everything a Demo change can touch. */
const demoState = () =>
  structuredClone({
    accounts: getDemoAccounts(),
    transfers: listDemoTransfers(),
    faults: demoEngine.listFaults(),
    institutions: demoEngine.listInstitutions(),
    networks: demoEngine.listNetworks(),
    clock: demoEngine.getClock(),
  });

async function open(tab: string, mode = "demo") {
  window.history.replaceState({}, "", `/?tab=${tab}&mode=${mode}&network=sandbox`);
  renderWithProviders(<App />);
  await wait(500);
}

const addTimeout = () => demoEngine.addFault({ target: "bank-b", type: "TIMEOUT", times: 1 });
const addBankC = () =>
  demoEngine.registerInstitution({
    id: "bank-c",
    name: "Bank C",
    type: "BANK",
    baseUrl: "http://localhost:9003",
    capabilities: ["ACCOUNT_DEBIT"],
  });

/** One row for each mutation of the Cockpit: how to get there online, and the click that starts it. */
const CHANGES: [string, () => Promise<void>, string | RegExp][] = [
  ["a transfer", () => open("workbench"), "Send Transfer"],
  [
    "a resolution in the Workbench",
    async () => {
      await open("workbench");
      await click(/Timeout → UNKNOWN/);
      await click("Run Preset");
    },
    "Resolve Transfer",
  ],
  [
    "a resolution in Traces",
    async () => {
      await open("workbench");
      await click(/Timeout → UNKNOWN/);
      await click("Run Preset");
      cleanup();
      await open("traces");
      await click(/tx-00001/);
    },
    "Resolve Transfer",
  ],
  ["a new fault rule", () => open("faults"), "Inject Fault Rule"],
  [
    "a removed fault rule",
    async () => {
      addTimeout();
      await open("faults");
    },
    /remove|delete/i,
  ],
  [
    "all fault rules removed",
    async () => {
      addTimeout();
      await open("faults");
    },
    "Clear All",
  ],
  ["a new institution", () => open("network"), "Register Institution"],
  [
    "a new member",
    async () => {
      addBankC();
      await open("network");
    },
    "Join sandbox",
  ],
  [
    "a clock advance",
    async () => {
      await open("workbench");
      await click(/^Virtual/);
    },
    "+24h",
  ],
];

let fresh: ReturnType<typeof demoState>;

beforeEach(() => {
  vi.useFakeTimers();
  resetDemoEngine();
  window.localStorage.clear();
  fresh = demoState();
  vi.spyOn(window, "confirm").mockReturnValue(true);
});

afterEach(() => {
  cleanup();
  onlineManager.setOnline(true);
  vi.useRealTimers();
  vi.restoreAllMocks();
  resetDemoEngine();
  window.history.replaceState({}, "", "/");
  window.localStorage.clear();
});

describe("Demo changes without a connection (#503)", () => {
  it.each(CHANGES)("applies %s at once, and only once", async (_what, arrive, action) => {
    await arrive();
    const before = demoState();
    await connection("offline");

    await click(action);
    const after = demoState();
    expect(after).not.toEqual(before);

    await connection("online");
    await wait(1_000);
    expect(demoState()).toEqual(after);
  });

  it.each(CHANGES)("drops %s when Reset comes before it ran", async (_what, arrive, action) => {
    await arrive();
    await connection("offline");

    await click(action, 45);
    await click("Reset");
    expect(demoState()).toEqual(fresh);

    await connection("online");
    await wait(1_000);
    expect(demoState()).toEqual(fresh);
  });

  it("applies a replay offline without changing balances, and drops it on Reset", async () => {
    await open("workbench");
    expect(button("Replay original request")).toBeDisabled();
    await click("Send Transfer");
    const afterSend = demoState();
    await connection("offline");

    await click("Replay original request");
    expect(demoState()).toEqual(afterSend);

    await connection("online");
    await wait(1_000);
    expect(demoState()).toEqual(afterSend);

    await connection("offline");
    await click("Replay original request", 45);
    await click("Reset");
    await connection("online");
    await wait(1_000);
    expect(demoState()).toEqual(fresh);
  });

  it("drops a conflict test when Reset comes before it ran", async () => {
    await open("workbench");
    await click("Send Transfer");
    await connection("offline");

    await click("Test 409 Conflict");
    expect(screen.getAllByText(/IDEMPOTENCY_CONFLICT/)).not.toHaveLength(0);
    await click("Test 409 Conflict", 45);
    await click("Reset");
    await connection("online");
    await wait(1_000);
    expect(demoState()).toEqual(fresh);
  });

  it("drops a transfer when Reset is clicked in the same task", async () => {
    await open("workbench");
    await connection("offline");

    await act(async () => {
      button("Send Transfer").click();
      button("Reset").click();
    });
    await wait(1_000);
    await connection("online");
    await wait(1_000);
    expect(demoState()).toEqual(fresh);
  });

  it("still holds a Live transfer back until the connection returns", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation((input, init) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
      if (init?.method === "POST") {
        return Promise.reject(new TypeError("offline"));
      }
      if (url.endsWith("/directory")) {
        return Promise.resolve(
          new Response(
            JSON.stringify({
              networkId: "sandbox",
              name: "Sandbox",
              currencies: ["USD"],
              participants: [
                {
                  id: "bank-a",
                  name: "Bank A",
                  type: "BANK",
                  baseUrl: "http://bank-a:9001",
                  capabilities: ["ACCOUNT_DEBIT", "ACCOUNT_CREDIT", "STATUS_QUERY"],
                  status: "ACTIVE",
                  provenance: "SYNTHETIC",
                },
                {
                  id: "bank-b",
                  name: "Bank B",
                  type: "BANK",
                  baseUrl: "http://bank-b:9002",
                  capabilities: ["ACCOUNT_DEBIT", "ACCOUNT_CREDIT", "STATUS_QUERY"],
                  status: "ACTIVE",
                  provenance: "SYNTHETIC",
                },
              ],
            }),
            { status: 200, headers: { "Content-Type": "application/json" } },
          ),
        );
      }
      return Promise.reject(new TypeError("offline"));
    });
    const posts = () => fetchMock.mock.calls.filter(([, init]) => init?.method === "POST").length;
    await open("workbench", "live");
    await connection("offline");

    await click("Send Transfer");
    expect(posts()).toBe(0);

    await connection("online");
    await wait(1_000);
    expect(posts()).toBe(1);
  });
});
