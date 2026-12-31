// @vitest-environment jsdom
import { act, cleanup, fireEvent, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { demoEngine, getDemoAccounts, listDemoTransfers, resetDemoEngine } from "@/mocks/demoEngine";
import { renderWithProviders } from "@/test/renderWithProviders";
import { App } from "./App";

vi.mock("@/features/workbench/TopologyCanvas", () => ({
  TopologyCanvas: () => <div data-testid="topology-canvas" />,
}));

const RESET_TOAST = "Demo balances, faults, and history reset";

const wait = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));
const button = (name: string | RegExp) => screen.getByRole("button", { name });
const urlTransaction = () => new URLSearchParams(window.location.search).get("tx");

function expectFreshDemo() {
  expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("1000.00");
  expect(getDemoAccounts()["bank-b:ACC-2"].balance).toBe("500.00");
  expect(listDemoTransfers()).toEqual([]);
  expect(demoEngine.listFaults()).toEqual([]);
  expect(urlTransaction()).toBeNull();
  expect(screen.queryByText(/tx-\d{5}/)).not.toBeInTheDocument();
}

beforeEach(async () => {
  vi.useFakeTimers();
  resetDemoEngine();
  window.localStorage.clear();
  window.history.replaceState({}, "", "/?tab=workbench&mode=demo&network=sandbox");
  renderWithProviders(<App />);
  await wait(500);
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.restoreAllMocks();
  resetDemoEngine();
  window.history.replaceState({}, "", "/");
  window.localStorage.clear();
});

describe("Demo reset (#354)", () => {
  it.each([
    ["in the same task as", null],
    ["while it is queued after", 45],
  ])("drops a payment when Reset comes %s Send", async (_when, delay) => {
    const confirm = vi.spyOn(window, "confirm");

    if (delay === null) {
      await act(async () => {
        button("Send Transfer").click();
        button("Reset").click();
      });
    } else {
      fireEvent.click(button("Send Transfer"));
      await wait(delay);
      fireEvent.click(button("Reset"));
    }
    await wait(1_000);

    expectFreshDemo();
    expect(screen.getByText(RESET_TOAST)).toBeInTheDocument();
    expect(screen.queryByText(/DEMO_RESET/)).not.toBeInTheDocument();
    expect(confirm).not.toHaveBeenCalled();

    fireEvent.click(button("Send Transfer"));
    await wait(1_000);
    expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("900.00");
    expect(urlTransaction()).toBe("tx-00001");
  });

  it("stops a preset whose fault rule was still queued", async () => {
    const addFault = vi.spyOn(demoEngine, "addFault");
    fireEvent.click(button(/Timeout → UNKNOWN/));
    fireEvent.click(button("Run Preset"));
    // The rules are read first, which takes 90 ms.
    await wait(135);
    expect(addFault).not.toHaveBeenCalled();
    fireEvent.click(button("Reset"));
    await wait(1_000);

    expectFreshDemo();
    expect(screen.queryByText(/DEMO_RESET/)).not.toBeInTheDocument();
  });

  it.each([
    ["the switch to Live API", () => button("Live API").click()],
    ["the unmount", () => cleanup()],
  ])("does nothing after %s in the same task", async (_what, leave) => {
    fireEvent.click(button("Send Transfer"));
    await wait(1_000);
    vi.spyOn(window, "confirm").mockReturnValue(true);
    vi.spyOn(globalThis, "fetch").mockRejectedValue(new TypeError("offline"));

    await act(async () => {
      button("Reset").click();
      leave();
    });
    await wait(1_000);

    expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("900.00");
    expect(screen.queryByText(RESET_TOAST)).not.toBeInTheDocument();
  });

  it("asks before it removes a payment, and keeps it when the answer is no", async () => {
    fireEvent.click(button("Send Transfer"));
    await wait(1_000);
    const confirm = vi.spyOn(window, "confirm").mockReturnValueOnce(false);

    fireEvent.click(button("Reset"));
    await wait(1_000);
    expect(confirm).toHaveBeenCalledWith(expect.stringMatching(/payments, fault rules/));
    expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("900.00");
    expect(urlTransaction()).toBe("tx-00001");
    expect(screen.queryByText(RESET_TOAST)).not.toBeInTheDocument();

    confirm.mockReturnValueOnce(true);
    fireEvent.click(button("Reset"));
    await wait(5_000);
    expectFreshDemo();
  });
});
