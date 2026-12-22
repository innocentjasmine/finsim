// @vitest-environment jsdom
import { cleanup, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { TransferResponse } from "@/api/types";
import { renderWithProviders } from "@/test/renderWithProviders";
import { App } from "./App";

const { api } = vi.hoisted(() => ({
  api: { listNetworks: vi.fn(), checkHealth: vi.fn(), getTransfer: vi.fn() },
}));

vi.mock("@/api/client", () => ({
  createFinSimApi: () => api,
  getStoredApiBaseUrl: () => "",
  getStoredOperatorToken: () => "",
  setStoredApiBaseUrl: vi.fn(),
  setStoredOperatorToken: vi.fn(),
  clearStoredOperatorToken: vi.fn(),
}));

vi.mock("@/features/workbench/WorkbenchView", () => ({
  WorkbenchView: ({ mode, activeTransfer }: { mode: string; activeTransfer: TransferResponse | null }) => (
    <div data-testid="workbench-state" data-mode={mode}>
      {activeTransfer?.transactionId ?? "no-active-transfer"}
    </div>
  ),
}));
vi.mock("@/features/traces/TracesView", () => ({
  TracesView: ({ selected }: { selected: TransferResponse | null }) => (
    <div data-testid="traces-state">{selected?.transactionId ?? "no-selected-transfer"}</div>
  ),
}));
vi.mock("@/features/faults/FaultsView", () => ({ FaultsView: () => <div>Fault view</div> }));
vi.mock("@/features/network/NetworkView", () => ({ NetworkView: () => <div>Network view</div> }));
vi.mock("@/components/clock/VirtualClockWidget", () => ({
  VirtualClockWidget: () => <div data-testid="virtual-clock" />,
}));

const savedTransfer: TransferResponse = {
  transactionId: "tx-restored",
  state: "COMPLETED",
  currentStage: "COMPLETED",
  reasonCode: null,
  emittedBy: null,
  pendingAction: "NONE",
  needsManualReview: false,
  from: { institutionId: "bank-a", accountReference: "ACC-1" },
  to: { institutionId: "bank-b", accountReference: "ACC-2" },
  money: { amount: "15.00", currency: "USD" },
  reference: "RESTORE",
  stageHistory: [],
  provenance: "SYNTHETIC",
};

beforeEach(() => {
  vi.clearAllMocks();
  window.localStorage.clear();
  window.sessionStorage.clear();
  document.documentElement.classList.remove("dark");
  api.listNetworks.mockResolvedValue([]);
  api.checkHealth.mockResolvedValue(true);
  api.getTransfer.mockResolvedValue(savedTransfer);
});

afterEach(() => {
  cleanup();
  window.history.replaceState({}, "", "/");
  document.querySelector('meta[name="robots"]')?.remove();
  window.localStorage.clear();
  window.sessionStorage.clear();
});

describe("App shell", () => {
  it("switches between Demo and Live API", async () => {
    const user = userEvent.setup();
    renderWithProviders(<App />);
    expect(screen.getByTestId("workbench-state")).toHaveAttribute("data-mode", "demo");

    await user.click(screen.getByRole("button", { name: "Live API" }));
    await waitFor(() =>
      expect(screen.getByTestId("workbench-state")).toHaveAttribute("data-mode", "live"),
    );
    expect(screen.getByTestId("workbench-state")).toHaveTextContent("no-active-transfer");
    await user.click(screen.getByRole("button", { name: "Demo Mode" }));
    expect(screen.getByTestId("workbench-state")).toHaveAttribute("data-mode", "demo");
  });

  it("fetches the selected transfer from a deep link", async () => {
    window.history.replaceState(
      {},
      "",
      `/?mode=live&tab=traces&tx=${savedTransfer.transactionId}`,
    );

    renderWithProviders(<App />);

    await waitFor(() => expect(screen.getByTestId("traces-state")).toHaveTextContent("tx-restored"));
    expect(screen.getByRole("button", { name: "Live API" })).toHaveClass("bg-white");
  });

  it("persists the selected theme", async () => {
    const user = userEvent.setup();
    renderWithProviders(<App />);
    await user.click(screen.getByTitle("Toggle theme"));
    await waitFor(() => expect(window.localStorage.getItem("finsim-theme")).toBe("light"));
    expect(document.documentElement).not.toHaveClass("dark");
  });

  it("closes the mobile drawer and Live API URL popover with Escape", async () => {
    const user = userEvent.setup();
    renderWithProviders(<App />);

    await user.click(screen.getByTitle("Open menu"));
    const menuButton = screen.getByTitle("Open menu");
    expect(menuButton).toHaveAttribute("aria-expanded", "true");
    expect(menuButton).toHaveAttribute("aria-controls", "mobile-nav-drawer");
    expect(screen.getByRole("button", { name: "Close navigation" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Close menu" })).toBeInTheDocument();
    await user.keyboard("{Escape}");
    expect(screen.queryByRole("button", { name: "Close navigation" })).not.toBeInTheDocument();
    expect(menuButton).toHaveAttribute("aria-expanded", "false");
    expect(menuButton).toHaveFocus();

    await user.click(screen.getByRole("button", { name: "Live API" }));
    await user.click(screen.getByRole("button", { name: "Configure Live API connection and Operator Token" }));
    expect(screen.getByRole("dialog", { name: "Live API Connection Settings" })).toBeInTheDocument();
    await user.keyboard("{Escape}");
    expect(screen.queryByRole("dialog", { name: "Live API Connection Settings" })).not.toBeInTheDocument();
  });

  it("fetches an uncached ?tx= deep link and synchronizes URL search params", async () => {
    const user = userEvent.setup();
    const uncachedTransfer: TransferResponse = {
      ...savedTransfer,
      transactionId: "tx-uncached",
    };
    api.listNetworks.mockResolvedValue([
      {
        id: "sandbox",
        name: "Sandbox",
        currencies: ["USD"],
        members: ["bank-a", "bank-b"],
        createdAt: "2026-01-01T00:00:00Z",
        provenance: "SYNTHETIC",
      },
      {
        id: "fednow",
        name: "FedNow Sim",
        currencies: ["USD"],
        members: ["bank-a", "bank-b"],
        createdAt: "2026-01-01T00:00:00Z",
        provenance: "SYNTHETIC",
      },
    ]);
    api.getTransfer.mockResolvedValueOnce(uncachedTransfer);
    window.history.replaceState({}, "", "/?tab=traces&tx=tx-uncached&network=fednow");

    renderWithProviders(<App />);

    await waitFor(() => expect(api.getTransfer).toHaveBeenCalledWith("tx-uncached"));
    await waitFor(() =>
      expect(screen.getByTestId("traces-state")).toHaveTextContent("tx-uncached"),
    );

    await user.click(screen.getAllByRole("button", { name: "Fault Rules" })[0]);
    await waitFor(() => {
      const params = new URLSearchParams(window.location.search);
      expect(params.get("tab")).toBe("faults");
      expect(params.get("network")).toBe("fednow");
      expect(params.get("tx")).toBe("tx-uncached");
    });
  });

  it("normalizes unknown network param and responds to browser popstate", async () => {
    api.listNetworks.mockResolvedValue([
      {
        id: "sandbox",
        name: "Sandbox",
        currencies: ["USD"],
        members: ["bank-a", "bank-b"],
        createdAt: "2026-01-01T00:00:00Z",
        provenance: "SYNTHETIC",
      },
    ]);
    window.history.replaceState({}, "", "/?tab=workbench&mode=demo&network=nonexistent");

    renderWithProviders(<App />);

    await waitFor(() => {
      const params = new URLSearchParams(window.location.search);
      expect(params.get("network")).toBe("sandbox");
    });

    window.history.replaceState({}, "", "/?tab=faults&mode=demo&network=sandbox");
    window.dispatchEvent(new PopStateEvent("popstate"));

    expect(await screen.findByText("Fault view")).toBeInTheDocument();
  });

  it("renders a single semantic h1, Docs/Home links, theme aria-label, and accurate robots meta", async () => {
    renderWithProviders(<App />);

    const headings = screen.getAllByRole("heading", { level: 1 });
    expect(headings).toHaveLength(1);
    expect(headings[0]).toHaveTextContent("FinSim Cockpit");

    expect(screen.getByRole("link", { name: "Docs" })).toHaveAttribute(
      "href",
      "https://finsim.mhnuk2007.tech/docs/",
    );
    expect(screen.getByRole("link", { name: "Home" })).toHaveAttribute(
      "href",
      "https://finsim.mhnuk2007.tech/",
    );
    expect(screen.getByRole("button", { name: "Switch to light theme" })).toBeInTheDocument();

    await waitFor(() => {
      const meta = document.querySelector<HTMLMetaElement>('meta[name="robots"]');
      expect(meta?.content).toBe("index, follow");
    });

    cleanup();
    window.history.replaceState({}, "", "/?tab=faults");
    renderWithProviders(<App />);
    await waitFor(() => {
      const meta = document.querySelector<HTMLMetaElement>('meta[name="robots"]');
      expect(meta?.content).toBe("noindex, follow");
    });
  });
});
