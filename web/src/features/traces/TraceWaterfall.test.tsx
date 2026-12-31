// @vitest-environment jsdom
import { cleanup, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { FinSimApiProvider } from "@/api/FinSimApiContext";
import type { TraceResponse, TransferResponse } from "@/api/types";
import { loadedTrace } from "@/test/loadedTrace";
import { renderWithProviders } from "@/test/renderWithProviders";
import { TraceWaterfall } from "./TraceWaterfall";

const unknownTransfer: TransferResponse = {
  transactionId: "tx-unknown",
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
  money: { amount: "50.00", currency: "USD" },
  reference: "TIMEOUT-DEMO",
  stageHistory: [],
  provenance: "SYNTHETIC",
};

const trace: TraceResponse = {
  transactionId: unknownTransfer.transactionId,
  events: [
    {
      at: "2026-12-09T10:00:00Z",
      kind: "OUTBOUND_CALL",
      stage: "CREDIT",
      target: "bank-b",
      request: { transactionId: "tx-unknown", amount: "50.00" },
      response: { status: "TIMEOUT" },
      durationMs: 1200,
    },
    {
      at: "2026-12-09T10:00:01Z",
      kind: "STATE_CHANGE",
      stage: "CREDIT",
      fromState: "IN_PROGRESS",
      toState: "UNKNOWN",
    },
  ],
};

const resolvedTransfer: TransferResponse = {
  ...unknownTransfer,
  state: "COMPLETED",
  currentStage: "RESOLUTION",
  pendingAction: "NONE",
};

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

describe("TraceWaterfall", () => {
  it("shows a trace event without a stage, which the contract allows", () => {
    const events = trace.events.map(({ stage: _stage, ...event }) => event);
    renderWithProviders(
      <TraceWaterfall mode="live" transfer={unknownTransfer} traceQuery={loadedTrace({ ...trace, events })} />,
    );

    expect(screen.getByText("bank-b", { selector: "strong" }).parentElement).toHaveTextContent(/^→ bank-b$/);
    expect(screen.getByText("UNKNOWN", { selector: "strong" }).parentElement).toHaveTextContent(
      /^IN_PROGRESS → UNKNOWN$/,
    );
  });

  it("shows lifecycle, UNKNOWN guidance, and the resolve action", async () => {
    const user = userEvent.setup();
    const onResolve = vi.fn();
    renderWithProviders(
      <TraceWaterfall mode="live" transfer={unknownTransfer} traceQuery={loadedTrace(trace)} onResolve={onResolve} />,
    );

    expect(screen.getByText("Lifecycle")).toBeInTheDocument();
    expect(screen.getAllByText("UNKNOWN").length).toBeGreaterThan(0);
    expect(screen.getByText(/Outcome uncertain — retries blocked/)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Resolve Transfer" }));
    expect(onResolve).toHaveBeenCalledWith("tx-unknown");
  });

  it("renders a normal completed lifecycle and the transition resolved from UNKNOWN", () => {
    renderWithProviders(
      <TraceWaterfall
        mode="live"
        transfer={resolvedTransfer}
        traceQuery={loadedTrace({
          transactionId: resolvedTransfer.transactionId,
          events: [
            {
              at: "2026-12-09T10:00:02Z",
              kind: "STATE_CHANGE",
              stage: "RESOLUTION",
              fromState: "UNKNOWN",
              toState: "COMPLETED",
            },
          ],
        })}
      />,
    );

    expect(screen.getByText("Lifecycle")).toBeInTheDocument();
    expect(screen.getAllByText("COMPLETED").length).toBeGreaterThan(0);
    const resolvedTransition = screen
      .getAllByText((_, element) => {
        const text = element?.textContent?.replace(/\s+/g, " ").trim() ?? "";
        return text.startsWith("RESOLUTION: UNKNOWN") && text.endsWith("COMPLETED");
      })
      .find((element) => element.classList.contains("truncate"));
    expect(resolvedTransition).toBeInTheDocument();
  });

  it("expands and collapses request and response JSON payloads", async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <TraceWaterfall mode="live" transfer={unknownTransfer} traceQuery={loadedTrace(trace)} />,
    );

    await user.click(screen.getByRole("button", { name: /Expand All/ }));
    expect(screen.getByText(/\"transactionId\": \"tx-unknown\"/)).toBeInTheDocument();
    expect(screen.getByText(/\"status\": \"TIMEOUT\"/)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: /Collapse All/ }));
    expect(screen.queryByText(/\"transactionId\": \"tx-unknown\"/)).not.toBeInTheDocument();
  });

  it("copies the trace command and exports the current transfer as JSON", async () => {
    const user = userEvent.setup();
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, "clipboard", {
      configurable: true,
      value: { writeText },
    });
    const createObjectURL = vi.fn(() => "blob:test");
    const revokeObjectURL = vi.fn();
    vi.stubGlobal("URL", {
      ...URL,
      createObjectURL,
      revokeObjectURL,
    });
    const click = vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => {});

    renderWithProviders(
      <TraceWaterfall mode="live" transfer={unknownTransfer} traceQuery={loadedTrace(trace)} />,
    );
    await user.click(screen.getByRole("button", { name: "Copy cURL" }));
    expect(writeText).toHaveBeenCalledWith(
      `curl -s ${window.location.origin}/api/v1/transfers/${unknownTransfer.transactionId}/trace | jq`,
    );

    await user.click(screen.getByRole("button", { name: "Copy CLI" }));
    expect(writeText).toHaveBeenCalledWith(
      `finsim trace ${unknownTransfer.transactionId}`,
    );

    await user.click(screen.getByRole("button", { name: "Export JSON" }));
    expect(createObjectURL).toHaveBeenCalledOnce();
    expect(click).toHaveBeenCalledOnce();
    expect(revokeObjectURL).toHaveBeenCalledWith("blob:test");
  });

  it("renders traversed UNKNOWN step on resolved transfers and uses shared context base URL", async () => {
    const user = userEvent.setup();
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, "clipboard", {
      configurable: true,
      value: { writeText },
    });

    const resolvedViaUnknown: TransferResponse = {
      ...unknownTransfer,
      state: "COMPLETED",
      currentStage: "COMPLETED",
      stageHistory: [
        { stage: "DEBIT", outcome: "COMPLETED", at: "2026-01-01T00:00:00.000Z", details: null },
        { stage: "CREDIT", outcome: "UNKNOWN", at: "2026-01-01T00:00:00.200Z", details: null },
        { stage: "CREDIT", outcome: "COMPLETED", at: "2026-01-01T00:00:01.000Z", details: null },
      ],
    };

    const { unmount } = renderWithProviders(
      <FinSimApiProvider mode="live" apiBaseUrl="http://localhost:8080">
        <TraceWaterfall mode="live" transfer={resolvedViaUnknown} traceQuery={loadedTrace(trace)} />
      </FinSimApiProvider>,
    );

    const unknownStep = screen.getByTitle(
      "Transfer paused in UNKNOWN for ADR 0001 reconciliation before settling",
    );
    expect(unknownStep).toBeInTheDocument();
    expect(unknownStep).toHaveTextContent("UNKNOWN");
    expect(screen.getAllByText("COMPLETED").length).toBeGreaterThanOrEqual(1);

    await user.click(screen.getByRole("button", { name: "Copy CLI" }));
    expect(writeText).toHaveBeenCalledWith(
      `finsim trace ${resolvedViaUnknown.transactionId} --finsim http://localhost:8080`,
    );
    unmount();
  });

  it("keeps the wait for Resolve apart from a slow participant", () => {
    const at = (ms: number) => new Date(Date.UTC(2026, 11, 9, 10) + ms).toISOString();
    renderWithProviders(
      <TraceWaterfall
        mode="live"
        transfer={resolvedTransfer}
        traceQuery={loadedTrace({
          transactionId: resolvedTransfer.transactionId,
          events: [
            { at: at(0), kind: "OUTBOUND_CALL", stage: "CREDIT", target: "bank-b", durationMs: 30_000 },
            { at: at(30_000), kind: "STATE_CHANGE", stage: "CREDIT", fromState: "IN_PROGRESS", toState: "UNKNOWN" },
            { at: at(75_000), kind: "STAGE", stage: "query_debit" },
            { at: at(75_010), kind: "OUTBOUND_CALL", stage: "query_debit", target: "bank-a", durationMs: 4_000 },
            { at: at(79_020), kind: "STAGE", stage: "query_credit" },
            { at: at(79_030), kind: "OUTBOUND_CALL", stage: "query_credit", target: "bank-b", durationMs: 2_000 },
            { at: at(141_030), kind: "STAGE", stage: "query_debit" },
            { at: at(141_050), kind: "STATE_CHANGE", stage: "resolve", fromState: "UNKNOWN", toState: "COMPLETED" },
          ],
        })}
      />,
    );

    expect(screen.getAllByText(/^Waited/).map((row) => row.textContent)).toEqual([
      "Waited 45s in UNKNOWN before the next step (not participant latency)",
      "Waited 1m in UNKNOWN before the next step (not participant latency)",
    ]);
    expect(screen.getAllByText(/^\+\d+ms$/).map((cell) => cell.textContent)).toEqual([
      "+0ms", "+30000ms", "+30000ms", "+30010ms", "+34020ms", "+34030ms", "+36030ms", "+36050ms",
    ]);
  });
});
