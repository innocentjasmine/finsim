// @vitest-environment jsdom
import { act, cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { FaultRuleDto, TransferResponse } from "@/api/types";
import { renderWithProviders } from "@/test/renderWithProviders";
import { WorkbenchView } from "./WorkbenchView";

vi.mock("@/features/workbench/TopologyCanvas", () => ({ TopologyCanvas: () => null }));

/** One Live server that every session of these tests works on. */
const { api, server } = vi.hoisted(() => {
  const server = { rules: [] as FaultRuleDto[], sent: 0 };
  return {
    server,
    api: {
      getNetworkDirectory: vi.fn(),
      getTrace: vi.fn(),
      listFaults: vi.fn(),
      addFault: vi.fn(),
      deleteFault: vi.fn(),
      clearFaults: vi.fn(),
      createTransfer: vi.fn(),
    },
  };
});

vi.mock("@/api/client", () => ({
  createFinSimApi: () => api,
  getStoredOperatorToken: () => null,
}));

const refusal = (status: number, code: string, message = code) =>
  Object.assign(new Error(message), { status, code });

const transfer: TransferResponse = {
  transactionId: "tx-preset",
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

const theirs: FaultRuleDto = { faultId: "theirs", target: "bank-c", type: "DELAY", delayMs: 5, times: 3 };
const onBankB: FaultRuleDto = { faultId: "late", target: "Bank-B", type: "DELAY", delayMs: 5 };

const PRESETS = [
  /Happy Path/,
  /Timeout → UNKNOWN/,
  /Duplicate Delivery/,
  /Lost Ack After Processing/,
];
const WITH_RULE = PRESETS.slice(1);

let switchNetwork: (networkId: string) => void;

function open() {
  function Session() {
    const [networkId, setNetworkId] = useState("sandbox");
    switchNetwork = setNetworkId;
    return (
      <WorkbenchView
        mode="live"
        networkId={networkId}
        activeTransfer={null}
        onTransferCreated={vi.fn()}
      />
    );
  }
  return renderWithProviders(<Session />);
}

const button = (name: string | RegExp) => screen.getByRole("button", { name });

async function run(preset: RegExp) {
  await userEvent.click(button(preset));
  await userEvent.click(button("Run Preset"));
}

const finished = () => waitFor(() => expect(button("Send Transfer")).toBeEnabled());

beforeEach(() => {
  vi.resetAllMocks();
  server.rules = [theirs];
  server.sent = 0;
  let nextId = 1;
  api.getNetworkDirectory.mockResolvedValue({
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
  });
  api.getTrace.mockResolvedValue({ transactionId: "tx-preset", events: [] });
  api.listFaults.mockImplementation(async () => [...server.rules]);
  api.addFault.mockImplementation(async (rule: FaultRuleDto) => {
    const added = { ...rule, faultId: `own-${nextId++}` };
    server.rules.push(added);
    return added;
  });
  api.deleteFault.mockImplementation(async (faultId: string) => {
    if (!server.rules.some((rule) => rule.faultId === faultId)) throw refusal(404, "NOT_FOUND");
    server.rules = server.rules.filter((rule) => rule.faultId !== faultId);
  });
  api.clearFaults.mockImplementation(async () => {
    server.rules = [];
  });
  // The first call of a transfer to bank-b uses up a rule on it that has one time left.
  api.createTransfer.mockImplementation(async () => {
    server.sent += 1;
    server.rules = server.rules.filter((rule) => rule.target !== "bank-b" || rule.times !== 1);
    return transfer;
  });
});

afterEach(() => cleanup());

describe("Workbench presets and the fault rules of others (#304)", () => {
  it.each(PRESETS)("%s leaves another session's rule and its count alone", async (preset) => {
    open();
    await run(preset);
    await finished();

    expect(server.sent).toBe(1);
    expect(server.rules).toEqual([theirs]);
    expect(api.clearFaults).not.toHaveBeenCalled();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  it.each(WITH_RULE)("%s takes its rule back when the transfer fails", async (preset) => {
    api.createTransfer.mockRejectedValue(refusal(422, "INSTITUTION_UNAVAILABLE"));
    open();
    await run(preset);
    await finished();

    expect(server.rules).toEqual([theirs]);
    expect(screen.getByRole("alert")).toHaveTextContent("INSTITUTION_UNAVAILABLE");
  });

  it.each(WITH_RULE)("%s takes its rule back after a switch of the network", async (preset) => {
    let added!: (rule: FaultRuleDto) => void;
    api.addFault.mockReturnValue(new Promise((resolve) => (added = resolve)));
    open();
    await run(preset);
    await waitFor(() => expect(api.addFault).toHaveBeenCalledOnce());

    act(() => switchNetwork("other"));
    const own: FaultRuleDto = { faultId: "own", target: "bank-b", type: "TIMEOUT", times: 1 };
    server.rules.push(own);
    await act(async () => added(own));
    await finished();

    expect(server.sent).toBe(0);
    expect(server.rules).toEqual([theirs]);
  });

  it.each(PRESETS)("%s changes nothing when the cached list lacks a rule on its banks", async (preset) => {
    open();
    await userEvent.click(button(preset));
    await screen.findByText(/Other fault rules stay as they are/);
    await waitFor(() => expect(api.listFaults).toHaveBeenCalledTimes(2));
    server.rules.push(onBankB);
    await userEvent.click(button("Run Preset"));
    await finished();

    expect(server.sent).toBe(0);
    expect(api.addFault).not.toHaveBeenCalled();
    expect(server.rules).toEqual([theirs, onBankB]);
    expect(screen.getByRole("alert")).toHaveTextContent("DELAY on Bank-B");
  });

  it.each(WITH_RULE)("%s stops when a rule appears while it adds its own", async (preset) => {
    const add = api.addFault.getMockImplementation()!;
    api.addFault.mockImplementation(async (rule: FaultRuleDto) => {
      server.rules.push(onBankB);
      return add(rule);
    });
    open();
    await run(preset);
    await finished();

    expect(server.sent).toBe(0);
    expect(server.rules).toEqual([theirs, onBankB]);
  });

  it("shows the rule, the transfer and a conflict before it changes anything", async () => {
    open();
    await userEvent.click(button(/Lost Ack After Processing/));
    const preview = screen.getByRole("region", { name: /Preview: Lost Ack/ });
    expect(preview).toHaveFocus();
    expect(preview).toHaveTextContent("TIMEOUT@CREDIT");
    expect(preview).toHaveTextContent("Sends USD 50.00 from bank-a:ACC-1 to bank-b:ACC-2");

    await userEvent.keyboard("{Escape}");
    expect(preview).not.toBeInTheDocument();
    expect(button(/Lost Ack After Processing/)).toHaveFocus();

    // Another session adds a rule after this one loaded its list.
    server.rules.push(onBankB);
    await userEvent.click(button(/Lost Ack After Processing/));
    expect(await screen.findByText(/Cannot run while other rules act/)).toHaveTextContent("DELAY on Bank-B");
    expect(button("Run Preset")).toBeDisabled();
    await userEvent.click(button("Cancel"));

    expect(api.addFault).not.toHaveBeenCalled();
    expect(server.sent).toBe(0);
  });

  it("configures nothing in read-only mode", async () => {
    api.addFault.mockRejectedValue(refusal(401, "OPERATOR_TOKEN_REQUIRED"));
    open();
    await run(/Timeout → UNKNOWN/);
    await finished();

    expect(screen.getByRole("alert")).toHaveTextContent("Read-Only Mode");
    expect(server.sent).toBe(0);
    expect(api.deleteFault).not.toHaveBeenCalled();
    expect(server.rules).toEqual([theirs]);
  });

  it("says that its rule may be there when the answer to it was lost", async () => {
    api.addFault.mockRejectedValue(new TypeError("Failed to fetch"));
    open();
    await run(/Timeout → UNKNOWN/);
    await finished();

    expect(server.sent).toBe(0);
    expect(screen.getByRole("alert")).toHaveTextContent(/Failed to fetch.*may have been added/);
  });

  it("names the rule it could not take back beside the failure of the transfer", async () => {
    api.createTransfer.mockRejectedValue(new TypeError("Failed to fetch"));
    api.deleteFault.mockRejectedValue(refusal(503, "UNAVAILABLE"));
    open();
    await run(/Lost Ack After Processing/);
    await finished();

    const alert = screen.getByRole("alert");
    expect(alert).toHaveTextContent("Failed to fetch");
    expect(alert).toHaveTextContent("(TIMEOUT on bank-b at CREDIT) may still be active");
  });

  it("runs once after a double click, and blocks every other submission until its rule is gone", async () => {
    let removed!: () => void;
    api.deleteFault.mockReturnValue(new Promise<void>((resolve) => (removed = resolve)));
    open();
    await userEvent.click(button(/Timeout → UNKNOWN/));
    await userEvent.dblClick(button("Run Preset"));
    await waitFor(() => expect(api.deleteFault).toHaveBeenCalledOnce());

    const others = within(document.body).getAllByRole("button", {
      name: /Happy Path|→ UNKNOWN \(|Duplicate Delivery|Lost Ack|Send Transfer|Test 409/,
    });
    expect(others).toHaveLength(6);
    for (const other of others) expect(other).toBeDisabled();

    await act(async () => removed());
    await finished();
    expect(server.sent).toBe(1);
    expect(api.addFault).toHaveBeenCalledOnce();
  });
});
