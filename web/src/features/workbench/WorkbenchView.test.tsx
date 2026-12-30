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
    createTransferWithMeta: vi.fn(),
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

function renderWorkbench(
  activeTransfer: TransferResponse | null = null,
  mode: "demo" | "live" = "live",
) {
  const callbacks = { onTransferCreated: vi.fn() };
  function Harness() {
    const [active, setActive] = useState(activeTransfer);
    const onTransferCreated = (transfer: TransferResponse) => {
      callbacks.onTransferCreated(transfer);
      setActive(transfer);
    };
    return (
      <WorkbenchView
        mode={mode}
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
  api.createTransferWithMeta.mockImplementation(
    async (networkId: string, idempotencyKey: string, body: unknown) => {
      const transfer = await api.createTransfer(networkId, idempotencyKey, body);
      return { transfer, status: 201, replayed: false };
    },
  );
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

  it("disables Replay original request before Send, keeps Live replay disabled, and replays the original key and payload in Demo mode via createTransferWithMeta", async () => {
    const user = userEvent.setup();
    api.createTransferWithMeta
      .mockResolvedValueOnce({ transfer: completed, status: 201, replayed: false })
      .mockResolvedValueOnce({ transfer: completed, status: 200, replayed: true });
    api.createTransfer.mockRejectedValueOnce(new Error("409 IDEMPOTENCY_CONFLICT"));
    renderWorkbench(null, "demo");

    const replayBtn = screen.getByRole("button", { name: "Replay original request" });
    const conflictBtn = screen.getByRole("button", { name: "Test 409 Conflict" });
    expect(replayBtn).toBeDisabled();
    expect(conflictBtn).toBeDisabled();

    await user.click(screen.getByRole("button", { name: "Send Transfer" }));
    await waitFor(() => expect(conflictBtn).toBeEnabled());
    expect(replayBtn).toBeEnabled();

    const firstKey = api.createTransferWithMeta.mock.calls[0]?.[1];
    // Edit form fields after first send: Replay must still submit the original payload & key.
    const amountInput = screen.getByDisplayValue("100.00");
    await user.clear(amountInput);
    await user.type(amountInput, "250.00");
    const refInput = screen.getByDisplayValue("DEMO-001");
    await user.clear(refInput);
    await user.type(refInput, "EDITED-REF");

    await user.click(replayBtn);
    await waitFor(() => expect(api.createTransferWithMeta).toHaveBeenCalledTimes(2));
    expect(api.createTransferWithMeta).toHaveBeenLastCalledWith(
      "sandbox",
      firstKey,
      expect.objectContaining({
        reference: "DEMO-001",
        money: expect.objectContaining({ amount: "100.00" }),
      }),
    );

    await user.click(conflictBtn);
    expect(await screen.findByRole("alert")).toHaveTextContent("409 IDEMPOTENCY_CONFLICT");
    expect(api.createTransfer).toHaveBeenLastCalledWith(
      "sandbox",
      firstKey,
      expect.objectContaining({ reference: "EDITED-REF-CONFLICT" }),
    );
  });

  it("keeps Replay original request disabled in Live mode even after a successful transfer (#302 / #494)", async () => {
    const user = userEvent.setup();
    api.createTransferWithMeta.mockResolvedValueOnce({
      transfer: completed,
      status: 201,
      replayed: false,
    });
    renderWorkbench(null, "live");

    const replayBtn = screen.getByRole("button", { name: "Replay original request" });
    expect(replayBtn).toBeDisabled();

    await user.click(screen.getByRole("button", { name: "Send Transfer" }));
    await waitFor(() => expect(api.createTransferWithMeta).toHaveBeenCalledOnce());
    expect(replayBtn).toBeDisabled();
  });

  it("recovers a completed transfer whose initial client response was lost", async () => {
    const user = userEvent.setup();
    api.createTransferWithMeta
      .mockRejectedValueOnce(new TypeError("Failed to fetch"))
      .mockResolvedValueOnce({ transfer: completed, status: 200, replayed: true });
    const { onTransferCreated } = renderWorkbench(null, "demo");

    await user.click(screen.getByRole("button", { name: "Send Transfer" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Failed to fetch");
    expect(onTransferCreated).not.toHaveBeenCalled();

    const firstKey = api.createTransferWithMeta.mock.calls[0]?.[1];
    const replayBtn = screen.getByRole("button", { name: "Replay original request" });
    expect(replayBtn).toBeEnabled();

    await user.click(replayBtn);
    await waitFor(() => expect(api.createTransferWithMeta).toHaveBeenCalledTimes(2));
    expect(api.createTransferWithMeta).toHaveBeenLastCalledWith(
      "sandbox",
      firstKey,
      expect.objectContaining({ reference: "DEMO-001" }),
    );
    expect(onTransferCreated).toHaveBeenLastCalledWith(completed);
    expect(api.resolveTransfer).not.toHaveBeenCalled();
  });

  it("hides Resolve for a previously selected UNKNOWN transfer when a new submission hits 409 RECONCILIATION_REQUIRED with no trusted txId", async () => {
    const user = userEvent.setup();
    const previousUnknown: TransferResponse = {
      ...unknown,
      transactionId: "tx-previous",
    };
    api.createTransferWithMeta
      .mockRejectedValueOnce(new TypeError("Network error"))
      .mockRejectedValueOnce(
        Object.assign(new Error("Custom reconciliation wording"), {
          status: 409,
          code: "RECONCILIATION_REQUIRED",
        }),
      );
    const { onTransferCreated } = renderWorkbench(previousUnknown, "demo");

    // Before the new submission, Resolve is available for tx-previous.
    expect(screen.getByRole("button", { name: "Resolve Transfer" })).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Send Transfer" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Network error");
    expect(screen.queryByRole("button", { name: "Resolve Transfer" })).not.toBeInTheDocument();
    expect(screen.getByRole("status")).toHaveTextContent("no trusted transaction ID");

    const firstKey = api.createTransferWithMeta.mock.calls[0]?.[1];
    await user.click(screen.getByRole("button", { name: "Replay original request" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Custom reconciliation wording");
    expect(api.createTransferWithMeta).toHaveBeenLastCalledWith(
      "sandbox",
      firstKey,
      expect.objectContaining({ reference: "DEMO-001" }),
    );
    expect(screen.queryByRole("button", { name: "Resolve Transfer" })).not.toBeInTheDocument();
    expect(api.resolveTransfer).not.toHaveBeenCalled();
    expect(onTransferCreated).not.toHaveBeenCalled();
  });

  it("keeps changed payload under the same key as a separate 409 IDEMPOTENCY_CONFLICT exercise", async () => {
    const user = userEvent.setup();
    api.createTransferWithMeta.mockResolvedValueOnce({
      transfer: completed,
      status: 201,
      replayed: false,
    });
    api.createTransfer.mockRejectedValueOnce(
      Object.assign(new Error("Alternate conflict wording"), {
        status: 409,
        code: "IDEMPOTENCY_CONFLICT",
      }),
    );
    renderWorkbench(null, "demo");

    await user.click(screen.getByRole("button", { name: "Send Transfer" }));
    const conflictBtn = screen.getByRole("button", { name: "Test 409 Conflict" });
    await waitFor(() => expect(conflictBtn).toBeEnabled());

    const firstKey = api.createTransferWithMeta.mock.calls[0]?.[1];
    await user.click(conflictBtn);
    expect(await screen.findByRole("alert")).toHaveTextContent("Alternate conflict wording");
    expect(api.createTransfer).toHaveBeenLastCalledWith(
      "sandbox",
      firstKey,
      expect.objectContaining({ reference: "DEMO-001-CONFLICT" }),
    );
  });

  it("clears retained replay context on network, mode, and scopeEpoch changes and drops late responses", async () => {
    const user = userEvent.setup();
    let resolveLate!: (result: {
      transfer: TransferResponse;
      status: number;
      replayed: boolean;
    }) => void;
    api.createTransferWithMeta
      .mockResolvedValueOnce({ transfer: completed, status: 201, replayed: false })
      .mockResolvedValueOnce({ transfer: completed, status: 201, replayed: false })
      .mockReturnValueOnce(
        new Promise((resolve) => {
          resolveLate = resolve;
        }),
      );

    let updateScope!: (next: {
      mode?: "demo" | "live";
      networkId?: string;
      scopeEpoch?: number;
    }) => void;
    function ScopeHarness() {
      const [scope, setScope] = useState({
        mode: "demo" as "demo" | "live",
        networkId: "sandbox",
        scopeEpoch: 0,
      });
      updateScope = (next) => setScope((prev) => ({ ...prev, ...next }));
      return (
        <WorkbenchView
          mode={scope.mode}
          networkId={scope.networkId}
          scopeEpoch={scope.scopeEpoch}
          activeTransfer={null}
          onTransferCreated={vi.fn()}
        />
      );
    }

    renderWithProviders(<ScopeHarness />);
    const replayBtn = screen.getByRole("button", { name: "Replay original request" });

    await user.click(screen.getByRole("button", { name: "Send Transfer" }));
    await waitFor(() => expect(replayBtn).toBeEnabled());

    // scopeEpoch reset clears replay context
    act(() => updateScope({ scopeEpoch: 1 }));
    await waitFor(() => expect(replayBtn).toBeDisabled());

    // networkId switch clears replay context
    await user.click(screen.getByRole("button", { name: "Send Transfer" }));
    await waitFor(() => expect(replayBtn).toBeEnabled());
    act(() => updateScope({ networkId: "other" }));
    await waitFor(() => expect(replayBtn).toBeDisabled());

    // mode switch while request is in flight disables Replay and ignores the late response
    await user.click(screen.getByRole("button", { name: "Send Transfer" }));
    await waitFor(() => expect(api.createTransferWithMeta).toHaveBeenCalledTimes(3));
    act(() => updateScope({ mode: "live" }));
    await waitFor(() => expect(replayBtn).toBeDisabled());
    await act(async () => {
      resolveLate({ transfer: completed, status: 201, replayed: false });
    });
    expect(replayBtn).toBeDisabled();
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
