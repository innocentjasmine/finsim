// @vitest-environment jsdom
import { cleanup, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { getDemoAccounts, resetDemoEngine } from "@/mocks/demoEngine";
import { renderWithProviders } from "@/test/renderWithProviders";
import { App } from "@/App";

vi.mock("@xyflow/react", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@xyflow/react")>();
  return {
    ...actual,
    Handle: () => null,
    Background: () => null,
    Controls: () => null,
    useReactFlow: () => ({ fitView: vi.fn() }),
    ReactFlow: ({ children }: { children: React.ReactNode }) => <div>{children}</div>,
  };
});

beforeEach(() => {
  resetDemoEngine();
  window.localStorage.clear();
  window.sessionStorage.clear();
  window.history.replaceState({}, "", "/?tab=workbench&mode=demo&network=sandbox");
});

afterEach(() => {
  cleanup();
  window.history.replaceState({}, "", "/");
  window.localStorage.clear();
  window.sessionStorage.clear();
});

describe("Issue #301: End-to-end Cockpit Demo Mode debit timeout recovery UI flow", () => {
  it("completes USD 100 transfer at 900.00 / 600.00 after DEBIT RESPONSE_LOST_AFTER_PROCESSING fault and Resolve", async () => {
    const user = userEvent.setup();
    renderWithProviders(<App />);

    // Open Fault Rules tab, add bank-a TIMEOUT DEBIT RESPONSE_LOST_AFTER_PROCESSING (times=1)
    await user.click(screen.getAllByRole("button", { name: /^Fault Rules/ })[0]);
    const targetSelect = await screen.findByLabelText("Target Institution");
    await screen.findByRole("option", { name: "bank-a" });
    await user.selectOptions(targetSelect, "bank-a");
    await user.selectOptions(screen.getByLabelText("Fault Type"), "TIMEOUT");
    await user.selectOptions(screen.getByLabelText("Workflow Stage (optional)"), "DEBIT");
    await user.selectOptions(
      screen.getByLabelText("Delivery Behavior"),
      "RESPONSE_LOST_AFTER_PROCESSING",
    );
    await user.click(screen.getByRole("button", { name: "Inject Fault Rule" }));
    await screen.findByText(/RESPONSE_LOST_AFTER_PROCESSING/);

    // Switch back to Workbench and send default USD 100 (bank-a:ACC-1 -> bank-b:ACC-2)
    await user.click(screen.getAllByRole("button", { name: /^Workbench$/ })[0]);
    await user.click(await screen.findByRole("button", { name: "Send Transfer" }));

    await screen.findByText(/Outcome uncertain — retries blocked/);
    await waitFor(() => {
      expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("900.00");
      expect(getDemoAccounts()["bank-b:ACC-2"].balance).toBe("500.00");
    });

    // Resolve once -> completes at 900.00 / 600.00 (never reverses confirmed debit)
    await user.click(screen.getByRole("button", { name: "Resolve Transfer" }));
    await waitFor(() => {
      expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("900.00");
      expect(getDemoAccounts()["bank-b:ACC-2"].balance).toBe("600.00");
    });
    expect(screen.getAllByText(/^COMPLETED$/).length).toBeGreaterThanOrEqual(1);
  }, 15_000);

  it("rejects USD 100 transfer at 1000.00 / 500.00 with FINSIM_TIMEOUT after DEBIT BEFORE_PROCESSING timeout and Resolve", async () => {
    const user = userEvent.setup();
    renderWithProviders(<App />);

    await user.click(screen.getAllByRole("button", { name: /^Fault Rules/ })[0]);
    const targetSelect = await screen.findByLabelText("Target Institution");
    await screen.findByRole("option", { name: "bank-a" });
    await user.selectOptions(targetSelect, "bank-a");
    await user.selectOptions(screen.getByLabelText("Fault Type"), "TIMEOUT");
    await user.selectOptions(screen.getByLabelText("Workflow Stage (optional)"), "DEBIT");
    await user.selectOptions(screen.getByLabelText("Delivery Behavior"), "BEFORE_PROCESSING");
    await user.click(screen.getByRole("button", { name: "Inject Fault Rule" }));

    await user.click(screen.getAllByRole("button", { name: /^Workbench$/ })[0]);
    await user.click(await screen.findByRole("button", { name: "Send Transfer" }));

    await screen.findByText(/Outcome uncertain — retries blocked/);
    expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("1000.00");
    expect(getDemoAccounts()["bank-b:ACC-2"].balance).toBe("500.00");

    await user.click(screen.getByRole("button", { name: "Resolve Transfer" }));
    await waitFor(() => {
      // The trace and the toast both name it.
      expect(screen.getAllByText(/FINSIM_TIMEOUT/)).toHaveLength(2);
    });
    expect(getDemoAccounts()["bank-a:ACC-1"].balance).toBe("1000.00");
    expect(getDemoAccounts()["bank-b:ACC-2"].balance).toBe("500.00");
  }, 15_000);
});
