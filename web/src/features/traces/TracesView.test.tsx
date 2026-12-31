// @vitest-environment jsdom
import { act, cleanup, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { FinSimApiProvider } from "@/api/FinSimApiContext";
import type { TraceEventDto, TraceResponse, TransferResponse } from "@/api/types";
import { renderWithProviders } from "@/test/renderWithProviders";
import { TracesView } from "./TracesView";

const { api } = vi.hoisted(() => ({
  api: {
    getTrace: vi.fn(),
    listTransfers: vi.fn(),
    getTransfer: vi.fn(),
    resolveTransfer: vi.fn(),
  },
}));

vi.mock("@/api/client", () => ({
  createFinSimApi: () => api,
  getStoredOperatorToken: () => null,
}));

const tx: TransferResponse = {
  transactionId: "tx-trace-test",
  networkId: "sandbox",
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
  state: "COMPLETED",
  currentStage: "COMPLETED",
  reasonCode: null,
  emittedBy: null,
  pendingAction: "NONE",
  needsManualReview: false,
  from: { institutionId: "bank-a", accountReference: "ACC-1" },
  to: { institutionId: "bank-b", accountReference: "ACC-2" },
  money: { amount: "5.00", currency: "USD" },
  reference: "TRACE-TEST",
  stageHistory: [],
  provenance: "SYNTHETIC",
};

beforeEach(() => {
  vi.clearAllMocks();
  api.listTransfers.mockResolvedValue({ items: [], total: 0, limit: 25, offset: 0 });
  api.getTrace.mockResolvedValue({ transactionId: tx.transactionId, events: [] });
  api.getTransfer.mockResolvedValue(tx);
  api.resolveTransfer.mockResolvedValue(tx);
});

afterEach(() => cleanup());

describe("TracesView", () => {
  it("shows transfers returned by Live history and loads details on selection", async () => {
    const user = userEvent.setup();
    const { stageHistory: _stages, ...summary } = tx;
    api.listTransfers.mockResolvedValue({ items: [summary], total: 26, limit: 25, offset: 0 });
    const onSelect = vi.fn();
    renderWithProviders(
      <TracesView mode="live" networkId="sandbox" selected={null} onSelect={onSelect} onUpdate={vi.fn()} />,
    );
    await user.click(await screen.findByRole("button", { name: /tx-trace-test/ }));
    await waitFor(() => expect(onSelect).toHaveBeenCalledWith(tx));
    expect(api.listTransfers).toHaveBeenCalledWith({ networkId: "sandbox", limit: 25, offset: 0 });
    await user.click(screen.getByRole("button", { name: "Next" }));
    await waitFor(() => expect(api.listTransfers).toHaveBeenCalledWith({ networkId: "sandbox", limit: 25, offset: 25 }));
  });

  it("shows a trace fetch error and lookup not-found error", async () => {
    const user = userEvent.setup();
    api.getTrace.mockRejectedValueOnce(new Error("trace service unavailable"));
    api.getTransfer.mockRejectedValueOnce(new Error("transfer not found"));
    renderWithProviders(
      <TracesView
        mode="live"
        networkId="sandbox"
        selected={tx}
        onSelect={vi.fn()}
        onUpdate={vi.fn()}
      />,
    );

    expect(await screen.findByText(/Could not fetch trace.*trace service unavailable/)).toBeInTheDocument();
    await user.type(screen.getByRole("textbox", { name: "Lookup transactionId" }), "missing");
    await user.click(screen.getByRole("button", { name: "Search transfer" }));
    expect(await screen.findByText("transfer not found")).toBeInTheDocument();
    await waitFor(() => expect(api.getTransfer).toHaveBeenCalledWith("missing"));
  });

  it("keeps the manual lookup selected when an earlier row request finishes late", async () => {
    const user = userEvent.setup();
    const lookedUp = { ...tx, transactionId: "tx-manual" };
    const onSelect = vi.fn();
    let finishRow!: (transfer: TransferResponse) => void;
    api.getTransfer
      .mockImplementationOnce(() => new Promise<TransferResponse>((resolve) => { finishRow = resolve; }))
      .mockResolvedValueOnce(lookedUp);
    api.listTransfers.mockResolvedValue({ items: [tx], total: 1, limit: 25, offset: 0 });
    renderWithProviders(
      <TracesView mode="live" networkId="sandbox" selected={null} onSelect={onSelect} onUpdate={vi.fn()} />,
    );
    await user.click(await screen.findByRole("button", { name: /tx-trace-test/ }));
    await user.type(screen.getByRole("textbox", { name: "Lookup transactionId" }), lookedUp.transactionId);
    await user.click(screen.getByRole("button", { name: "Search transfer" }));
    await waitFor(() => expect(onSelect).toHaveBeenCalledWith(lookedUp));
    await act(async () => finishRow(tx));
    expect(onSelect).toHaveBeenCalledTimes(1);
  });

  it("discards a pending lookup when the Live API base URL changes", async () => {
    const user = userEvent.setup();
    const onSelect = vi.fn();
    let finishLookup!: (transfer: TransferResponse) => void;
    api.getTransfer.mockImplementationOnce(() => new Promise<TransferResponse>((resolve) => { finishLookup = resolve; }));
    function ConnectionHarness() {
      const [url, setUrl] = useState("https://first.example");
      return (
        <FinSimApiProvider mode="live" apiBaseUrl={url}>
          <button type="button" onClick={() => setUrl("https://second.example")}>Switch connection</button>
          <TracesView mode="live" networkId="sandbox" selected={null} onSelect={onSelect} onUpdate={vi.fn()} />
        </FinSimApiProvider>
      );
    }
    renderWithProviders(<ConnectionHarness />);
    await user.type(screen.getByRole("textbox", { name: "Lookup transactionId" }), tx.transactionId);
    await user.click(screen.getByRole("button", { name: "Search transfer" }));
    await user.click(screen.getByRole("button", { name: "Switch connection" }));
    await act(async () => finishLookup(tx));
    expect(onSelect).not.toHaveBeenCalled();
  });

  it("refreshes history and the resolved trace without replacing a newer selection", async () => {
    const user = userEvent.setup();
    const pending: TransferResponse = { ...tx, state: "UNKNOWN" };
    const other = { ...tx, transactionId: "tx-other" };
    const onUpdate = vi.fn();
    let finishResolve!: (transfer: TransferResponse) => void;
    api.resolveTransfer.mockImplementationOnce(
      () => new Promise<TransferResponse>((resolve) => { finishResolve = resolve; }),
    );
    api.getTransfer.mockResolvedValueOnce(other);
    api.listTransfers.mockResolvedValue({ items: [other], total: 1, limit: 25, offset: 0 });

    function SelectionHarness() {
      const [selection, setSelection] = useState(pending);
      return (
        <TracesView
          mode="live"
          networkId="sandbox"
          selected={selection}
          onSelect={setSelection}
          onUpdate={(updated) => {
            onUpdate(updated);
            setSelection(updated);
          }}
        />
      );
    }
    const { queryClient } = renderWithProviders(<SelectionHarness />);

    await user.click(screen.getByRole("button", { name: "Resolve Transfer" }));
    await waitFor(() => expect(api.resolveTransfer).toHaveBeenCalledWith(pending.transactionId));
    await user.click(await screen.findByRole("button", { name: /tx-other/ }));
    await waitFor(() => expect(api.getTrace).toHaveBeenCalledWith(other.transactionId));

    await act(async () => finishResolve(tx));
    await waitFor(() => expect(api.listTransfers).toHaveBeenCalledTimes(2));
    expect(queryClient.getQueryState(["trace", "live", "", pending.transactionId, "UNKNOWN"])?.isInvalidated)
      .toBe(true);
    expect(onUpdate).not.toHaveBeenCalled();
  });

  it("ignores a stale UNKNOWN detail response that arrives after a newer refresh", async () => {
    const user = userEvent.setup();
    const pending: TransferResponse = { ...tx, state: "UNKNOWN" };
    let finishStale!: (transfer: TransferResponse) => void;
    api.getTransfer
      .mockImplementationOnce(() => new Promise<TransferResponse>((resolve) => { finishStale = resolve; }))
      .mockResolvedValueOnce(tx);

    function SelectionHarness() {
      const [selection, setSelection] = useState<TransferResponse>(pending);
      return (
        <TracesView
          mode="live"
          networkId="sandbox"
          selected={selection}
          onSelect={setSelection}
          onUpdate={setSelection}
        />
      );
    }
    renderWithProviders(<SelectionHarness />);
    const refresh = screen.getByRole("button", { name: "Refresh transfers" });
    await user.click(refresh);
    await waitFor(() => expect(api.getTransfer).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(refresh).toBeEnabled());
    await user.click(refresh);
    await waitFor(() => expect(screen.queryByRole("button", { name: "Resolve Transfer" })).not.toBeInTheDocument());

    await act(async () => finishStale(pending));
    expect(screen.queryByRole("button", { name: "Resolve Transfer" })).not.toBeInTheDocument();
    expect(screen.queryByText(/Could not refresh/)).not.toBeInTheDocument();
  });

  it("ignores an outstanding refresh that arrives after a local resolve", async () => {
    const user = userEvent.setup();
    const pending: TransferResponse = { ...tx, state: "UNKNOWN" };
    let finishRefresh!: (transfer: TransferResponse) => void;
    api.getTransfer.mockImplementationOnce(
      () => new Promise<TransferResponse>((resolve) => { finishRefresh = resolve; }),
    );

    function SelectionHarness() {
      const [selection, setSelection] = useState<TransferResponse>(pending);
      return (
        <TracesView
          mode="live"
          networkId="sandbox"
          selected={selection}
          onSelect={setSelection}
          onUpdate={setSelection}
        />
      );
    }
    renderWithProviders(<SelectionHarness />);
    await user.click(screen.getByRole("button", { name: "Refresh transfers" }));
    await waitFor(() => expect(api.getTransfer).toHaveBeenCalledTimes(1));
    await user.click(screen.getByRole("button", { name: "Resolve Transfer" }));
    await waitFor(() => expect(screen.queryByRole("button", { name: "Resolve Transfer" })).not.toBeInTheDocument());

    await act(async () => finishRefresh(pending));
    expect(screen.queryByRole("button", { name: "Resolve Transfer" })).not.toBeInTheDocument();
    expect(screen.queryByText(/Could not refresh/)).not.toBeInTheDocument();
  });

  it("clears the stale-detail banner after a failed refresh is followed by a successful one", async () => {
    const user = userEvent.setup();
    const pending: TransferResponse = { ...tx, state: "UNKNOWN" };
    api.getTransfer
      .mockRejectedValueOnce(new Error("network down"))
      .mockResolvedValueOnce(tx);

    function SelectionHarness() {
      const [selection, setSelection] = useState<TransferResponse>(pending);
      return (
        <TracesView
          mode="live"
          networkId="sandbox"
          selected={selection}
          onSelect={setSelection}
          onUpdate={setSelection}
        />
      );
    }
    renderWithProviders(<SelectionHarness />);
    const refresh = screen.getByRole("button", { name: "Refresh transfers" });
    await user.click(refresh);
    expect(await screen.findByText(/Could not refresh/)).toBeInTheDocument();

    await waitFor(() => expect(refresh).toBeEnabled());
    await user.click(refresh);
    await waitFor(() => expect(screen.queryByText(/Could not refresh/)).not.toBeInTheDocument());
    expect(screen.queryByRole("button", { name: "Resolve Transfer" })).not.toBeInTheDocument();
  });

  it("refreshes the selected transfer when history is refreshed after an external resolve", async () => {
    const user = userEvent.setup();
    const pending = { ...tx, state: "UNKNOWN" as const };
    const onUpdate = vi.fn();
    api.listTransfers.mockResolvedValue({ items: [tx], total: 1, limit: 25, offset: 0 });
    renderWithProviders(
      <TracesView mode="live" networkId="sandbox" selected={pending} onSelect={vi.fn()} onUpdate={onUpdate} />,
    );
    await user.click(screen.getByRole("button", { name: "Refresh transfers" }));
    await waitFor(() => expect(api.getTransfer).toHaveBeenCalledWith(pending.transactionId));
    await waitFor(() => expect(onUpdate).toHaveBeenCalledWith(tx));
  });

  it.each([
    [{ state: "COMPLETED" as const }, "resolved (COMPLETED)"],
    [{ state: "UNKNOWN" as const }, "is still UNKNOWN"],
    [{ state: "REJECTED" as const, reasonCode: "AC04" }, "was rejected (AC04)"],
  ])("announces the outcome of a resolve (%o)", async (result, outcome) => {
    const user = userEvent.setup();
    const pending = { ...tx, state: "UNKNOWN" as const };
    api.resolveTransfer.mockResolvedValueOnce({ ...tx, ...result });
    renderWithProviders(
      <TracesView mode="live" networkId="sandbox" selected={pending} onSelect={vi.fn()} onUpdate={vi.fn()} />,
    );
    await user.click(screen.getByRole("button", { name: "Resolve Transfer" }));
    const toast = await screen.findByText(new RegExp(`^Transfer ${tx.transactionId} ${outcome.replace(/[()]/g, "\\$&")}`));
    expect(toast.closest("[aria-live]")).not.toBeNull();
  });

  it("ignores a resolve error from an earlier network even when the transfer ID matches", async () => {
    const user = userEvent.setup();
    const pending = { ...tx, state: "UNKNOWN" as const };
    let failResolve!: (error: Error) => void;
    api.resolveTransfer.mockImplementationOnce(
      () => new Promise<TransferResponse>((_, reject) => { failResolve = reject; }),
    );
    function NetworkHarness() {
      const [networkId, setNetworkId] = useState("sandbox");
      return (
        <>
          <button type="button" onClick={() => setNetworkId("another-network")}>Switch network</button>
          <TracesView mode="live" networkId={networkId} selected={pending} onSelect={vi.fn()} onUpdate={vi.fn()} />
        </>
      );
    }
    const { queryClient } = renderWithProviders(<NetworkHarness />);
    await user.click(screen.getByRole("button", { name: "Resolve Transfer" }));
    await waitFor(() => expect(api.resolveTransfer).toHaveBeenCalledWith(pending.transactionId));
    await user.click(screen.getByRole("button", { name: "Switch network" }));
    await act(async () => failResolve(new Error("Old resolve failed")));
    await waitFor(() => expect(queryClient.getMutationCache().getAll()[0]?.state.status).toBe("error"));
    expect(screen.queryByText(/Old resolve failed/)).not.toBeInTheDocument();
  });
});

describe("the trace of the selected transfer", () => {
  const event = (stage: string): TraceEventDto => ({ at: "2026-01-01T00:00:00Z", kind: "STAGE", stage });
  const other = { ...tx, transactionId: "tx-other" };
  type Answer = { resolve: (trace: TraceResponse) => void; reject: (reason: Error) => void };

  /** Each request for a trace waits for `answers[n]`. */
  function renderTraces(first: TransferResponse, next: TransferResponse) {
    const answers: Answer[] = [];
    api.getTrace.mockImplementation(
      () => new Promise<TraceResponse>((resolve, reject) => answers.push({ resolve, reject })),
    );
    function Harness() {
      const [selected, setSelected] = useState(first);
      return (
        <>
          <button type="button" onClick={() => setSelected(next)}>
            select next
          </button>
          <TracesView mode="live" networkId="sandbox" selected={selected} onSelect={vi.fn()} onUpdate={vi.fn()} />
        </>
      );
    }
    renderWithProviders(<Harness />);
    return answers;
  }
  const answerWith = (answer: Answer, id: string, ...stages: string[]) =>
    act(async () => answer.resolve({ transactionId: id, events: stages.map(event) }));

  it("is loading until the answer, which may be empty", async () => {
    const answers = renderTraces(tx, other);
    expect(await screen.findByText("Loading trace…")).toBeInTheDocument();
    expect(screen.queryByText(/events\)/)).not.toBeInTheDocument();
    expect(screen.queryByText("No trace events recorded yet.")).not.toBeInTheDocument();

    await answerWith(answers[0], tx.transactionId);
    expect(await screen.findByText("Execution Trace (0 events)")).toBeInTheDocument();
    expect(screen.getByText("No trace events recorded yet.")).toBeInTheDocument();
    expect(screen.queryByText("Loading trace…")).not.toBeInTheDocument();
  });

  it("can be asked for again after an error", async () => {
    const user = userEvent.setup();
    const answers = renderTraces(tx, other);
    await waitFor(() => expect(answers).toHaveLength(1));
    await act(async () => answers[0].reject(new Error("trace service unavailable")));
    expect(await screen.findByRole("alert")).toHaveTextContent("trace service unavailable");
    expect(screen.queryByText("No trace events recorded yet.")).not.toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Retry" }));
    expect(await screen.findByText("Could not fetch the trace yet, retrying…")).toBeInTheDocument();
    await answerWith(answers[1], tx.transactionId, "FIRST");
    expect(await screen.findByText("Execution Trace (1 events)")).toBeInTheDocument();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  it("stays visible while it is refreshed, and says when that failed", async () => {
    const user = userEvent.setup();
    const answers = renderTraces(tx, other);
    await waitFor(() => expect(answers).toHaveLength(1));
    await answerWith(answers[0], tx.transactionId, "FIRST");
    await screen.findByText("FIRST");
    await user.click(screen.getByRole("button", { name: "Refresh transfers" }));
    expect(await screen.findByText("Refreshing…")).toBeInTheDocument();
    expect(screen.getByText("FIRST")).toBeInTheDocument();

    await act(async () => answers[1].reject(new Error("trace service unavailable")));
    expect(await screen.findByRole("alert")).toHaveTextContent("The events below may be out of date.");
    expect(screen.getByText("FIRST")).toBeInTheDocument();
    expect(screen.queryByText("Refreshing…")).not.toBeInTheDocument();
  });

  it("keeps its events when its state changes", async () => {
    const user = userEvent.setup();
    const answers = renderTraces({ ...tx, state: "UNKNOWN" }, tx);
    await waitFor(() => expect(answers).toHaveLength(1));
    await answerWith(answers[0], tx.transactionId, "FIRST");
    await screen.findByText("FIRST");

    await user.click(screen.getByRole("button", { name: "select next" }));
    await waitFor(() => expect(answers).toHaveLength(2));
    expect(screen.getByText("Execution Trace (1 events)")).toBeInTheDocument();
    expect(screen.getByText("Refreshing…")).toBeInTheDocument();
    await answerWith(answers[1], tx.transactionId, "FIRST", "SECOND");
    expect(await screen.findByText("Execution Trace (2 events)")).toBeInTheDocument();
  });

  it("never shows the events of another transfer", async () => {
    const user = userEvent.setup();
    const answers = renderTraces(tx, other);
    await waitFor(() => expect(answers).toHaveLength(1));
    await answerWith(answers[0], tx.transactionId, "FIRST");
    await screen.findByText("FIRST");

    await user.click(screen.getByRole("button", { name: "select next" }));
    expect(await screen.findByText("Loading trace…")).toBeInTheDocument();
    expect(screen.queryByText("FIRST")).not.toBeInTheDocument();
    await answerWith(answers[1], other.transactionId, "SECOND");
    expect(await screen.findByText("SECOND")).toBeInTheDocument();
  });
});
