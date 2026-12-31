// @vitest-environment jsdom
import { act, cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { FaultRuleDto, Institution, TransferResponse } from "@/api/types";
import { renderWithProviders } from "@/test/renderWithProviders";
import { TopologyCanvas } from "./TopologyCanvas";

const { fitView } = vi.hoisted(() => ({ fitView: vi.fn() }));

vi.mock("@xyflow/react", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@xyflow/react")>();
  return {
    ...actual,
    Handle: () => null,
    Background: () => null,
    Controls: () => null,
    useReactFlow: () => ({ fitView }),
    ReactFlow: ({
      nodes,
      edges,
      nodeTypes,
      children,
    }: {
      nodes: { id: string; type?: string; data: unknown }[];
      edges: { id: string; source: string; target: string; label?: string; animated?: boolean }[];
      nodeTypes: Record<string, React.ComponentType<{ data: unknown }>>;
      children: React.ReactNode;
    }) => (
      <div>
        {nodes.map((node) => {
          const NodeComponent = nodeTypes[node.type ?? ""];
          return NodeComponent ? (
            <div key={node.id} data-testid="node" data-id={node.id}>
              <NodeComponent data={node.data} />
            </div>
          ) : null;
        })}
        {edges.map((edge) => (
          <span
            key={edge.id}
            data-testid={edge.id}
            data-animated={String(edge.animated)}
            data-source={edge.source}
            data-target={edge.target}
          >
            {edge.label}
          </span>
        ))}
        {children}
      </div>
    ),
  };
});

const participants: Institution[] = [
  {
    id: "bank-a",
    name: "Bank A",
    type: "BANK",
    baseUrl: "http://bank-a",
    capabilities: ["ACCOUNT_DEBIT", "ACCOUNT_CREDIT"],
    status: "ACTIVE",
    provenance: "SYNTHETIC",
  },
  {
    id: "bank-b",
    name: "Bank B",
    type: "BANK",
    baseUrl: "http://bank-b",
    capabilities: ["ACCOUNT_DEBIT", "ACCOUNT_CREDIT"],
    status: "ACTIVE",
    provenance: "SYNTHETIC",
  },
];

const selfTransfer: TransferResponse = {
  transactionId: "tx-self",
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
  to: { institutionId: "bank-a", accountReference: "ACC-2" },
  money: { amount: "12.00", currency: "USD" },
  reference: "SELF",
  stageHistory: [],
  provenance: "SYNTHETIC",
};

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  fitView.mockClear();
  document.documentElement.classList.remove("dark");
});

function expectBankBToBankAPayment(directory: Institution[]) {
  const reversedPayment: TransferResponse = {
    ...selfTransfer,
    state: "COMPLETED",
    currentStage: "COMPLETED",
    from: { institutionId: "bank-b", accountReference: "ACC-2" },
    to: { institutionId: "bank-a", accountReference: "ACC-1" },
  };
  renderWithProviders(
    <TopologyCanvas
      participants={directory}
      faults={[]}
      activeTransfer={reversedPayment}
      onQuickToggleTimeout={vi.fn()}
    />,
  );

  const debitEdge = screen.getByTestId("e-bank-b-hub");
  expect(debitEdge).toHaveAttribute("data-source", "bank:bank-b");
  expect(debitEdge).toHaveAttribute("data-target", "hub");
  const creditEdge = screen.getByTestId("e-bank-a-hub");
  expect(creditEdge).toHaveAttribute("data-source", "hub");
  expect(creditEdge).toHaveAttribute("data-target", "bank:bank-a");
  expect(creditEdge).toHaveTextContent("CREDIT");
}

describe("TopologyCanvas", () => {
  it("orients payment legs by role, not participant order", () => {
    expectBankBToBankAPayment(participants);
  });

  it("orients payment legs after the directory is reordered", () => {
    expectBankBToBankAPayment([...participants].reverse());
  });

  it("shows both DEBIT and CREDIT badges for a same institution transfer", () => {
    renderWithProviders(
      <TopologyCanvas
        participants={participants}
        faults={[]}
        activeTransfer={selfTransfer}
        onQuickToggleTimeout={vi.fn()}
      />,
    );

    expect(screen.getByText("DEBIT / CREDIT")).toBeInTheDocument();
  });

  it("quick toggle targets the selected institution's TIMEOUT fault", async () => {
    const user = userEvent.setup();
    const onQuickToggleTimeout = vi.fn();
    const faults: FaultRuleDto[] = [
      { faultId: "delay-b", target: "bank-b", type: "DELAY" },
      { faultId: "timeout-a", target: "bank-a", type: "TIMEOUT" },
    ];
    renderWithProviders(
      <TopologyCanvas
        participants={participants}
        faults={faults}
        activeTransfer={null}
        onQuickToggleTimeout={onQuickToggleTimeout}
      />,
    );

    await user.click(screen.getByRole("button", { name: "Clear TIMEOUT for bank-a" }));
    await user.click(screen.getByRole("button", { name: "+ Inject TIMEOUT for bank-b" }));
    expect(onQuickToggleTimeout.mock.calls).toEqual([["bank-a"], ["bank-b"]]);
  });

  it("keeps an institution named like the hub apart from it", async () => {
    const user = userEvent.setup();
    const onQuickToggleTimeout = vi.fn();
    const namesake: Institution = { ...participants[0], id: "finsim-hub", name: "Hub Bank" };
    const canvas = (directory: Institution[]) => (
      <TopologyCanvas
        participants={directory}
        faults={[{ faultId: "timeout-hub", target: "finsim-hub", type: "TIMEOUT" }]}
        activeTransfer={null}
        onQuickToggleTimeout={onQuickToggleTimeout}
      />
    );
    const expectDistinctNodes = () => {
      const ids = screen.getAllByTestId("node").map((node) => node.dataset.id);
      expect(new Set(ids).size).toBe(4);
      const ends = screen
        .getAllByTestId(/^e-/)
        .map((edge) => [edge.dataset.source, edge.dataset.target]);
      expect(ends).toHaveLength(3);
      for (const [source, target] of ends) {
        expect(ids).toContain(source);
        expect(ids).toContain(target);
        expect(source).not.toBe(target);
      }
    };

    const { rerender } = render(canvas([...participants, namesake]));
    expectDistinctNodes();
    // The directory comes back sorted another way, then once more as it was.
    rerender(canvas([namesake, ...participants]));
    expectDistinctNodes();
    rerender(canvas([...participants, { ...namesake }]));
    expectDistinctNodes();

    await user.click(screen.getByRole("button", { name: "Clear TIMEOUT for finsim-hub" }));
    expect(onQuickToggleTimeout.mock.calls).toEqual([["finsim-hub"]]);
  });
});

it("keeps labels visible and fits without animation when reduced motion is enabled", async () => {
  let onChange = () => {};
  const media = {
    matches: true,
    addEventListener: (_event: string, listener: () => void) => { onChange = listener; },
    removeEventListener: vi.fn(),
  };
  vi.stubGlobal("matchMedia", vi.fn(() => media));
  const pending: TransferResponse = {
    ...selfTransfer,
    state: "UNKNOWN",
    currentStage: "CREDIT_LEG",
    to: { institutionId: "bank-b", accountReference: "ACC-2" },
  };

  renderWithProviders(
    <TopologyCanvas
      participants={participants}
      faults={[]}
      activeTransfer={pending}
      onQuickToggleTimeout={vi.fn()}
    />,
  );

  expect(screen.getByText("CREDIT TIMEOUT")).toBeInTheDocument();
  expect(screen.getByTestId("e-bank-a-hub")).toHaveAttribute("data-animated", "false");
  expect(screen.getByTestId("e-bank-b-hub")).toHaveAttribute("data-animated", "false");
  await waitFor(() => expect(fitView).toHaveBeenCalledWith({ padding: 0.18, duration: 0 }));

  act(() => {
    media.matches = false;
    onChange();
  });
  expect(screen.getByTestId("e-bank-a-hub")).toHaveAttribute("data-animated", "true");
  expect(screen.getByTestId("e-bank-b-hub")).toHaveAttribute("data-animated", "true");
});
