// @vitest-environment jsdom
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { FaultRuleDto, TransferResponse } from "@/api/types";
import { ToastProvider } from "@/components/shared/Toast";
import { FaultsView } from "@/features/faults/FaultsView";
import { NetworkView } from "@/features/network/NetworkView";
import { TraceWaterfall } from "@/features/traces/TraceWaterfall";
import { TracesView } from "@/features/traces/TracesView";
import { findTimeoutFaultForTarget, summarizeFaultTypes } from "@/features/workbench/topologyPresentation";
import { loadedTrace } from "@/test/loadedTrace";

const { api, showToast } = vi.hoisted(() => ({
  api: {
    listFaults: vi.fn(),
    listInstitutions: vi.fn(),
    clearFaults: vi.fn(),
    deleteFault: vi.fn(),
    listNetworks: vi.fn(),
    getNetworkDirectory: vi.fn(),
    registerInstitution: vi.fn(),
    addNetworkMember: vi.fn(),
    resolveTransfer: vi.fn(),
    getTrace: vi.fn(),
    listTransfers: vi.fn(),
  },
  showToast: vi.fn(),
}));

vi.mock("@/api/client", () => ({
  createFinSimApi: () => api,
  getStoredOperatorToken: () => null,
}));
vi.mock("@/components/shared/Toast", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@/components/shared/Toast")>();
  return { ...actual, useToast: () => ({ showToast, dismissToast: vi.fn() }) };
});

function renderWithProviders(element: React.ReactElement) {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  return {
    ...render(
      <QueryClientProvider client={queryClient}>
        <ToastProvider>{element}</ToastProvider>
      </QueryClientProvider>,
    ),
    queryClient,
  };
}

const timeoutFault: FaultRuleDto = { faultId: "f-timeout", target: "bank-b", type: "TIMEOUT" };
const delayFault: FaultRuleDto = { faultId: "f-delay", target: "bank-b", type: "DELAY", delayMs: 0 };
const duplicateFault: FaultRuleDto = {
  faultId: "f-duplicate",
  target: "bank-b",
  type: "DUPLICATE_DELIVERY",
};

const noEvents = loadedTrace({ transactionId: "tx-1", events: [] });

const transfer: TransferResponse = {
  transactionId: "tx-cockpit-regression",
  networkId: "sandbox",
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
  state: "UNKNOWN",
  currentStage: "CREDIT_LEG",
  reasonCode: null,
  emittedBy: null,
  pendingAction: "RETRY_CREDIT",
  needsManualReview: false,
  from: { institutionId: "bank-a", accountReference: "ACC-1" },
  to: { institutionId: "bank-b", accountReference: "ACC-2" },
  money: { amount: "10.00", currency: "USD" },
  reference: "cockpit-regression",
  stageHistory: [],
  provenance: "SYNTHETIC",
};

beforeEach(() => {
  vi.clearAllMocks();
  api.listTransfers.mockResolvedValue({ items: [], total: 0, limit: 25, offset: 0 });
  api.listFaults.mockResolvedValue([timeoutFault, delayFault, duplicateFault]);
  api.listInstitutions.mockResolvedValue([]);
  api.clearFaults.mockResolvedValue(undefined);
  api.listNetworks.mockResolvedValue([]);
  api.getNetworkDirectory.mockResolvedValue({ participants: [] });
  api.registerInstitution.mockResolvedValue({ id: "bank-c" });
  api.resolveTransfer.mockResolvedValue(transfer);
  api.getTrace.mockResolvedValue({ transactionId: transfer.transactionId, events: [] });
});

afterEach(() => cleanup());

describe("Cockpit fault, trace, and network regressions", () => {
  it("selects TIMEOUT independently and summarizes all fault types with counts", () => {
    const faults = [delayFault, duplicateFault, timeoutFault, { ...timeoutFault, faultId: "f-2" }];
    expect(findTimeoutFaultForTarget(faults, "bank-b")?.faultId).toBe("f-timeout");
    expect(findTimeoutFaultForTarget([delayFault, duplicateFault], "bank-b")).toBeUndefined();
    expect(summarizeFaultTypes(faults)).toEqual([
      { type: "DELAY", count: 1 },
      { type: "DUPLICATE_DELIVERY", count: 1 },
      { type: "TIMEOUT", count: 2 },
    ]);
  });

  it("shows zero delay and clears rules through the atomic endpoint", async () => {
    api.listFaults.mockResolvedValueOnce([timeoutFault, delayFault, duplicateFault]);
    api.listFaults.mockResolvedValueOnce([]);
    renderWithProviders(<FaultsView mode="live" />);
    expect(await screen.findByText("p=1, delay=0ms")).toBeTruthy();
    fireEvent.click(await screen.findByRole("button", { name: /Clear All/ }));
    await waitFor(() => expect(api.clearFaults).toHaveBeenCalledOnce());
    await waitFor(() => expect(api.listFaults).toHaveBeenCalledTimes(2));
    expect(await screen.findByText(/No active faults/)).toBeTruthy();
  });

  it("reports unexpected atomic clear-all failures", async () => {
    api.clearFaults.mockRejectedValueOnce(new Error("clear failed"));
    renderWithProviders(<FaultsView mode="live" />);
    fireEvent.click(await screen.findByRole("button", { name: /Clear All/ }));
    expect((await screen.findByRole("alert")).textContent).toContain("clear failed");
    expect(showToast).toHaveBeenCalledWith("clear failed", "error", { announced: false });
  });

  it("updates the institution URL default when mode changes", async () => {
    const view = renderWithProviders(<NetworkView mode="demo" networkId="sandbox" />);
    await screen.findByText("Base URL");
    const baseUrl = view.container.querySelector("#inst-base-url") as HTMLInputElement;
    expect((baseUrl as HTMLInputElement).value).toBe("http://localhost:9003");
    api.registerInstitution.mockRejectedValueOnce(new Error("register failed"));
    fireEvent.click(screen.getByRole("button", { name: "Register Institution" }));
    expect((await screen.findByRole("alert")).textContent).toContain("register failed");
    view.rerender(
      <QueryClientProvider client={view.queryClient}>
        <ToastProvider><NetworkView mode="live" networkId="another-network" /></ToastProvider>
      </QueryClientProvider>,
    );
    await waitFor(() =>
      expect((view.container.querySelector("#inst-base-url") as HTMLInputElement).value).toBe(
        "http://bank-c:9003",
      ),
    );
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("keeps a registered institution in the picker when the auto-join fails", async () => {
    const created = { id: "bank-c", name: "Bank C" };
    api.listInstitutions.mockResolvedValueOnce([]);
    api.listInstitutions.mockResolvedValue([created]);
    api.registerInstitution.mockResolvedValueOnce(created);
    api.addNetworkMember.mockRejectedValueOnce(new Error("join conflict"));
    const view = renderWithProviders(<NetworkView mode="live" networkId="sandbox" />);
    await screen.findByText("Base URL");
    fireEvent.click(screen.getByRole("button", { name: "Register Institution" }));
    expect((await screen.findByRole("alert")).textContent).toContain("join conflict");
    await waitFor(() => {
      const picker = view.container.querySelector("#existing-member-id");
      expect(picker?.textContent ?? "").toContain("bank-c (Bank C)");
    });
  });

  it("disables cURL copy in Demo Mode and reports Live Mode clipboard failures", async () => {
    const demo = renderWithProviders(<TraceWaterfall mode="demo" transfer={transfer} traceQuery={noEvents} />);
    expect((screen.getByRole("button", { name: "Copy cURL" }) as HTMLButtonElement).disabled).toBe(true);
    expect(screen.getByRole("note").textContent).toContain("Live Mode only");
    demo.unmount();

    Object.defineProperty(navigator, "clipboard", {
      configurable: true,
      value: { writeText: vi.fn().mockRejectedValue(new Error("blocked")) },
    });
    renderWithProviders(<TraceWaterfall mode="live" transfer={transfer} traceQuery={noEvents} />);
    fireEvent.click(screen.getByRole("button", { name: "Copy cURL" }));
    await waitFor(() =>
      expect(showToast).toHaveBeenCalledWith(
        "Could not copy cURL command. Check clipboard permissions and try again.",
        "error",
      ),
    );
  });

  it("copies a working Live Mode trace command when clipboard access succeeds", async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, "clipboard", {
      configurable: true,
      value: { writeText },
    });
    renderWithProviders(<TraceWaterfall mode="live" transfer={transfer} traceQuery={noEvents} />);
    expect((screen.getByRole("button", { name: "Copy cURL" }) as HTMLButtonElement).disabled).toBe(false);
    fireEvent.click(screen.getByRole("button", { name: "Copy cURL" }));
    await waitFor(() => expect(writeText).toHaveBeenCalledWith(
      `curl -s ${window.location.origin}/api/v1/transfers/${transfer.transactionId}/trace | jq`,
    ));
    expect(showToast).toHaveBeenCalledWith("cURL command copied to clipboard", "info");
  });

  it("keeps resolve failures visible in TracesView", async () => {
    api.resolveTransfer.mockRejectedValueOnce(new Error("resolve failed"));
    renderWithProviders(
      <TracesView
        mode="live"
        networkId="sandbox"
        selected={transfer}
        onSelect={vi.fn()}
        onUpdate={vi.fn()}
      />,
    );
    fireEvent.click(await screen.findByRole("button", { name: "Resolve Transfer" }));
    expect((await screen.findByRole("alert")).textContent).toContain("resolve failed");
  });
});
