// @vitest-environment jsdom
import { cleanup, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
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

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

describe("a payment answered with something other than a transfer (#355)", () => {
  it.each([
    ["HTML", "<!doctype html><html></html>", 200],
    ["malformed JSON", '{"transactionId":', 201],
    ["an unexpected 204", null, 204],
  ])("keeps the submitted key after %s", async (_name, body, status) => {
    const fetchMock = vi.fn().mockImplementation((url: string, init?: RequestInit) => {
      if (init?.method === "POST") return Promise.resolve(new Response(body, { status }));
      const answer = url.endsWith("/directory")
        ? {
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
          }
        : [];
      return Promise.resolve(new Response(JSON.stringify(answer)));
    });
    vi.stubGlobal("fetch", fetchMock);
    const onTransferCreated = vi.fn();
    const user = userEvent.setup();
    renderWithProviders(
      <WorkbenchView
        mode="live"
        networkId="sandbox"
        activeTransfer={null}
        onTransferCreated={onTransferCreated}
      />,
    );
    const key = screen.getByLabelText<HTMLInputElement>("Idempotency-Key").value;

    const sendButton = screen.getByRole("button", { name: "Send Transfer" });
    await vi.waitFor(() => expect(sendButton).toBeEnabled());
    await user.click(sendButton);

    expect(await screen.findByText(/Latest submission outcome unconfirmed/)).toBeInTheDocument();
    expect(screen.getByText(key)).toBeInTheDocument();
    expect(screen.getByLabelText("Idempotency-Key")).toHaveValue(key);
    expect(screen.getAllByText(/INVALID_RESPONSE.*may have been applied/).length).toBeGreaterThan(0);
    expect(onTransferCreated).not.toHaveBeenCalled();
  });
});
