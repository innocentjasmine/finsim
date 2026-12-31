// @vitest-environment jsdom
import { cleanup, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { demoEngine, resetDemoEngine } from "@/mocks/demoEngine";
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
    ReactFlow: ({
      nodes,
      nodeTypes,
    }: {
      nodes: { id: string; type?: string; data: unknown }[];
      nodeTypes: Record<string, React.ComponentType<{ data: unknown }>>;
    }) => (
      <>
        {nodes.map((node) => {
          const NodeComponent = nodeTypes[node.type ?? ""];
          return (
            <div key={node.id} data-testid={`node-${node.id}`}>
              <NodeComponent data={node.data} />
            </div>
          );
        })}
      </>
    ),
  };
});

beforeEach(() => resetDemoEngine());
afterEach(() => cleanup());

const START = ["USD 1,000.00", "USD 500.00", "USD 1,000.00", "USD 500.00"];

async function expectBalances(balances: string[]) {
  const row = (await screen.findByText("Demo Balances:")).parentElement as HTMLElement;
  // Both banks have an ACC-1 and an ACC-2.
  const accounts = ["bank-a:ACC-1", "bank-a:ACC-2", "bank-b:ACC-1", "bank-b:ACC-2"];
  for (const [index, key] of accounts.entries()) {
    const [bank, account] = key.split(":");
    const node = await screen.findByTestId(`node-bank:${bank}`);
    expect(within(node).getByText(account).parentElement).toHaveTextContent(
      `${account}${balances[index]}`,
    );
    expect(within(row).getByText(`${key}:`, { exact: false })).toHaveTextContent(
      `${key}: ${balances[index]}`,
    );
  }
}

it.each([
  ["a whole amount", "100", "ACC-2", ["USD 900.00", "USD 500.00", "USD 1,000.00", "USD 600.00"]],
  ["a fraction", "0.125", "ACC-2", ["USD 999.875", "USD 500.00", "USD 1,000.00", "USD 500.125"]],
  [
    "the smallest amount",
    "0.00000001",
    "ACC-2",
    ["USD 999.99999999", "USD 500.00", "USD 1,000.00", "USD 500.00000001"],
  ],
  ["a debit that was reversed", "0.00000001", "ACC-CLOSED", START],
])("shows the exact Demo balances after %s", async (_case, amount, accountReference, balances) => {
  const transfer = demoEngine.createTransfer("sandbox", "key-balances-001", {
    from: { institutionId: "bank-a", accountReference: "ACC-1" },
    to: { institutionId: "bank-b", accountReference },
    money: { amount, currency: "USD" },
    reference: "BALANCES",
  });
  expect(transfer.state).toBe(accountReference === "ACC-CLOSED" ? "REJECTED" : "COMPLETED");
  renderWithProviders(
    <WorkbenchView mode="demo" networkId="sandbox" activeTransfer={transfer} onTransferCreated={vi.fn()} />,
  );

  await expectBalances(balances);
});

it("keeps the currency of the Demo accounts when another one is refused", async () => {
  const user = userEvent.setup();
  renderWithProviders(
    <WorkbenchView mode="demo" networkId="sandbox" activeTransfer={null} onTransferCreated={vi.fn()} />,
  );

  const currency = screen.getByLabelText("Currency");
  await user.clear(currency);
  await user.type(currency, "EUR");
  await expectBalances(START);
  await user.click(screen.getByRole("button", { name: "Send Transfer" }));
  expect(await screen.findAllByText(/Currency 'EUR' is not supported/)).not.toHaveLength(0);
  await expectBalances(START);
});
