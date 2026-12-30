// @vitest-environment jsdom
import { act, cleanup, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { TransferResponse } from "@/api/types";
import { renderWithProviders } from "@/test/renderWithProviders";
import { WorkbenchView } from "./WorkbenchView";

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

const { api } = vi.hoisted(() => ({
  api: {
    getNetworkDirectory: vi.fn(),
    listFaults: vi.fn(),
    getTrace: vi.fn(),
    clearFaults: vi.fn(),
    addFault: vi.fn(),
    deleteFault: vi.fn(),
    createTransfer: vi.fn(),
    resolveTransfer: vi.fn(),
  },
}));

vi.mock("@/api/client", () => ({
  createFinSimApi: () => api,
  getStoredOperatorToken: () => null,
}));

const completed: TransferResponse = {
  transactionId: "tx-happy",
  state: "COMPLETED",
  currentStage: "COMPLETED",
  reasonCode: null,
  emittedBy: null,
  pendingAction: "NONE",
  needsManualReview: false,
  from: { institutionId: "bank-a", accountReference: "ACC-1" },
  to: { institutionId: "bank-b", accountReference: "ACC-2" },
  money: { amount: "100.00", currency: "USD" },
  reference: "HAPPY-PATH",
  stageHistory: [],
  provenance: "SYNTHETIC",
};

const unknown: TransferResponse = {
  ...completed,
  transactionId: "tx-unknown",
  state: "UNKNOWN",
  currentStage: "CREDIT_LEG",
  pendingAction: "RETRY_CREDIT",
};

function renderWorkbench(activeTransfer: TransferResponse | null = null) {
  const callbacks = { onTransferCreated: vi.fn() };
  function Harness() {
    const [active, setActive] = useState(activeTransfer);
    const onTransferCreated = (transfer: TransferResponse) => {
      callbacks.onTransferCreated(transfer);
      setActive(transfer);
    };
    return (
      <WorkbenchView
        mode="live"
        networkId="sandbox"
        activeTransfer={active}
        onTransferCreated={onTransferCreated}
      />
    );
  }
  return {
    onTransferCreated: callbacks.onTransferCreated,
    ...renderWithProviders(<Harness />),
  };
}

beforeEach(() => {
  vi.clearAllMocks();
  api.getNetworkDirectory.mockResolvedValue({
    networkId: "sandbox",
    name: "Sandbox",
    currencies: ["USD"],
    participants: [],
  });
  api.listFaults.mockResolvedValue([]);
  api.getTrace.mockResolvedValue({ transactionId: "tx-happy", events: [] });
  api.clearFaults.mockResolvedValue(undefined);
  api.addFault.mockResolvedValue({ faultId: "fault-new" });
  api.deleteFault.mockResolvedValue(undefined);
  api.createTransfer.mockResolvedValue(completed);
  api.resolveTransfer.mockResolvedValue(completed);
});

afterEach(() => cleanup());

describe("WorkbenchView workflows", () => {
  it("runs the happy path preset and reports its transfer", async () => {
    const user = userEvent.setup();
    const { onTransferCreated } = renderWorkbench();

    await user.click(screen.getByRole("button", { name: /Happy Path/ }));
    await waitFor(() => expect(api.createTransfer).toHaveBeenCalledOnce());
    expect(api.createTransfer).toHaveBeenCalledWith(
      "sandbox",
      expect.stringMatching(/^happy-/),
      expect.objectContaining({ reference: "HAPPY-PATH" }),
    );
    expect(onTransferCreated).toHaveBeenCalledWith(completed);
  });

  it("runs Timeout → UNKNOWN, exposes resolution, and resolves the transfer", async () => {
    const user = userEvent.setup();
    api.createTransfer.mockResolvedValueOnce(unknown);
    api.resolveTransfer.mockResolvedValueOnce(completed);
    const { onTransferCreated } = renderWorkbench();

    await user.click(screen.getByRole("button", { name: /Timeout → UNKNOWN/ }));
    await screen.findByText(/Outcome uncertain — retries blocked/);
    expect(api.addFault).toHaveBeenCalledWith(
      expect.objectContaining({ target: "bank-b", type: "TIMEOUT", times: 1 }),
    );
    expect(onTransferCreated).toHaveBeenCalledWith(unknown);

    await user.click(screen.getByRole("button", { name: "Resolve Transfer" }));
    await waitFor(() => expect(api.resolveTransfer).toHaveBeenCalledWith("tx-unknown"));
    expect(onTransferCreated).toHaveBeenLastCalledWith(completed);
  });

  it("disables Replay original request before Send and replays the original key and payload after edits", async () => {
    const user = userEvent.setup();
    api.createTransfer
      .mockResolvedValueOnce(completed)
      .mockResolvedValueOnce(completed)
      .mockRejectedValueOnce(new Error("409 IDEMPOTENCY_CONFLICT"));
    renderWorkbench();

    const replayBtn = screen.getByRole("button", { name: "Replay original request" });
    const conflictBtn = screen.getByRole("button", { name: "Test 409 Conflict" });
    expect(replayBtn).toBeDisabled();
    expect(conflictBtn).toBeDisabled();

    await user.click(screen.getByRole("button", { name: "Send Transfer" }));
    await waitFor(() => expect(conflictBtn).toBeEnabled());
    expect(replayBtn).toBeEnabled();

    const firstKey = api.createTransfer.mock.calls[0]?.[1];
    // Edit form fields after first send: Replay must still submit the original payload & key.
    const amountInput = screen.getByDisplayValue("100.00");
    await user.clear(amountInput);
    await user.type(amountInput, "250.00");
    const refInput = screen.getByDisplayValue("DEMO-001");
    await user.clear(refInput);
    await user.type(refInput, "EDITED-REF");

    await user.click(replayBtn);
    await waitFor(() => expect(api.createTransfer).toHaveBeenCalledTimes(2));
    expect(api.createTransfer).toHaveBeenLastCalledWith(
      "sandbox",
      firstKey,
      expect.objectContaining({
        reference: "DEMO-001",
        money: expect.objectContaining({ amount: "100.00" }),
      }),
    );

    await user.click(conflictBtn);
    expect(await screen.findByRole("alert")).toHaveTextContent("409 IDEMPOTENCY_CONFLICT");
    expect(api.createTransfer).toHaveBeenCalledTimes(3);
    expect(api.createTransfer).toHaveBeenLastCalledWith(
      "sandbox",
      firstKey,
      expect.objectContaining({ reference: "EDITED-REF-CONFLICT" }),
    );
  });

  it("copies finsim transfer CLI command with current form inputs", async () => {
    const user = userEvent.setup();
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, "clipboard", {
      configurable: true,
      value: { writeText },
    });

    renderWorkbench();
    await user.click(screen.getByRole("button", { name: "Copy CLI" }));
    expect(writeText).toHaveBeenCalledWith(
      expect.stringMatching(
        /^finsim transfer --network sandbox --from bank-a:ACC-1 --to bank-b:ACC-2 --amount 100\.00 --currency USD --reference DEMO-001 --idempotency-key tx-/,
      ),
    );
  });

  it("drops a pending Send Transfer UNKNOWN reply after switching networks", async () => {
    const user = userEvent.setup();
    let resolveSend!: (tx: TransferResponse) => void;
    api.createTransfer.mockReturnValue(
      new Promise<TransferResponse>((resolve) => {
        resolveSend = resolve;
      }),
    );
    const onTransferCreated = vi.fn();
    let switchNetwork!: (id: string) => void;
    function SwitchHarness() {
      const [net, setNet] = useState("sandbox");
      switchNetwork = setNet;
      return (
        <WorkbenchView
          mode="live"
          networkId={net}
          activeTransfer={null}
          onTransferCreated={onTransferCreated}
        />
      );
    }
    renderWithProviders(<SwitchHarness />);

    await user.click(screen.getByRole("button", { name: "Send Transfer" }));
    await waitFor(() => expect(api.createTransfer).toHaveBeenCalledOnce());

    act(() => switchNetwork("other"));

    await act(async () => {
      resolveSend(unknown);
    });

    expect(onTransferCreated).not.toHaveBeenCalled();
    expect(screen.queryByRole("button", { name: "Resolve Transfer" })).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Test 409 Conflict" })).toBeDisabled();
  });

  it("drops a pending Resolve Transfer reply after switching networks", async () => {
    const user = userEvent.setup();
    let resolveCall!: (tx: TransferResponse) => void;
    api.resolveTransfer.mockReturnValue(
      new Promise<TransferResponse>((resolve) => {
        resolveCall = resolve;
      }),
    );
    const onTransferCreated = vi.fn();
    let switchNetwork!: (id: string) => void;
    function SwitchHarness() {
      const [net, setNet] = useState("sandbox");
      const [active, setActive] = useState<TransferResponse | null>(unknown);
      switchNetwork = (id) => {
        setNet(id);
        setActive(null);
      };
      return (
        <WorkbenchView
          mode="live"
          networkId={net}
          activeTransfer={active}
          onTransferCreated={onTransferCreated}
        />
      );
    }
    renderWithProviders(<SwitchHarness />);

    await user.click(screen.getByRole("button", { name: "Resolve Transfer" }));
    await waitFor(() => expect(api.resolveTransfer).toHaveBeenCalledWith("tx-unknown"));

    act(() => switchNetwork("other"));

    await act(async () => {
      resolveCall(completed);
    });

    expect(onTransferCreated).not.toHaveBeenCalled();
  });

  it("aborts the Timeout preset without sending or overwriting draft after a network switch", async () => {
    const user = userEvent.setup();
    let resolveFault!: (rule: { faultId: string }) => void;
    api.addFault.mockReturnValue(
      new Promise<{ faultId: string }>((resolve) => {
        resolveFault = resolve;
      }),
    );
    const onTransferCreated = vi.fn();
    let switchNetwork!: (id: string) => void;
    function SwitchHarness() {
      const [net, setNet] = useState("sandbox");
      switchNetwork = setNet;
      return (
        <WorkbenchView
          mode="live"
          networkId={net}
          activeTransfer={null}
          onTransferCreated={onTransferCreated}
        />
      );
    }
    renderWithProviders(<SwitchHarness />);

    await user.click(screen.getByRole("button", { name: /Timeout → UNKNOWN/ }));
    await waitFor(() => expect(api.addFault).toHaveBeenCalledOnce());

    act(() => switchNetwork("other"));

    const refInput = screen.getByLabelText("Reference");
    await user.clear(refInput);
    await user.type(refInput, "NEW-DRAFT");

    await act(async () => {
      resolveFault({ faultId: "fault-stale" });
    });

    expect(api.createTransfer).not.toHaveBeenCalled();
    expect(refInput).toHaveValue("NEW-DRAFT");
    expect(screen.getByRole("button", { name: "Test 409 Conflict" })).toBeDisabled();
    expect(onTransferCreated).not.toHaveBeenCalled();
  });

  it("invalidates the originating fault cache when Timeout preset addFault resolves after a network switch", async () => {
    const user = userEvent.setup();
    let resolveFault!: (rule: { faultId: string }) => void;
    api.addFault.mockReturnValue(
      new Promise<{ faultId: string }>((resolve) => {
        resolveFault = resolve;
      }),
    );
    let switchNetwork!: (id: string) => void;
    function SwitchHarness() {
      const [net, setNet] = useState("sandbox");
      switchNetwork = setNet;
      return (
        <WorkbenchView
          mode="live"
          networkId={net}
          activeTransfer={null}
          onTransferCreated={vi.fn()}
        />
      );
    }
    const { queryClient } = renderWithProviders(<SwitchHarness />);
    const invalidateSpy = vi.spyOn(queryClient, "invalidateQueries");

    await user.click(screen.getByRole("button", { name: /Timeout → UNKNOWN/ }));
    await waitFor(() => expect(api.addFault).toHaveBeenCalledOnce());

    act(() => switchNetwork("other"));
    invalidateSpy.mockClear();

    await act(async () => {
      resolveFault({ faultId: "fault-created" });
    });

    expect(api.createTransfer).not.toHaveBeenCalled();
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: ["faults", "live", ""] });
  });
});
