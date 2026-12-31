// @vitest-environment jsdom
import { act, cleanup, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/renderWithProviders";
import { NetworkView } from "./NetworkView";

const { api } = vi.hoisted(() => ({
  api: {
    listNetworks: vi.fn(),
    listInstitutions: vi.fn(),
    getNetworkDirectory: vi.fn(),
    registerInstitution: vi.fn(),
    addNetworkMember: vi.fn(),
  },
}));

vi.mock("@/api/client", () => ({
  createFinSimApi: () => api,
  getStoredOperatorToken: () => null,
}));

const institution = (id: string, status = "ACTIVE") => ({
  id,
  name: `Name of ${id}`,
  type: "BANK",
  baseUrl: `http://${id}:9000`,
  capabilities: ["ACCOUNT_DEBIT"],
  status,
});

/** What the registry holds; the directory shows its active members only. */
let registry: { institutions: ReturnType<typeof institution>[]; memberIds: string[] };

beforeEach(() => {
  vi.resetAllMocks();
  registry = { institutions: [institution("bank-a"), institution("bank-b")], memberIds: ["bank-a"] };
  api.listNetworks.mockImplementation(async () => [
    {
      id: "sandbox",
      name: "Sandbox",
      scheme: { id: "instant" },
      currencies: ["USD"],
      memberIds: [...registry.memberIds],
    },
  ]);
  api.listInstitutions.mockImplementation(async () => [...registry.institutions]);
  api.getNetworkDirectory.mockImplementation(async () => ({
    participants: registry.institutions.filter(
      (i) => registry.memberIds.includes(i.id) && i.status === "ACTIVE",
    ),
  }));
  api.registerInstitution.mockImplementation(async ({ id }: { id: string }) => {
    const created = institution(id);
    registry.institutions.push(created);
    return created;
  });
  api.addNetworkMember.mockImplementation(async (_networkId: string, id: string) => {
    registry.memberIds.push(id);
  });
});

afterEach(() => cleanup());

const register = () => screen.getByRole("button", { name: "Register Institution" });
const join = () => screen.getByRole("button", { name: "Join sandbox" });
const picker = () => screen.getByLabelText<HTMLSelectElement>("Add registered participant:");
const offered = () => [...picker().options].map((option) => option.value);

async function open() {
  renderWithProviders(<NetworkView mode="live" networkId="sandbox" />);
  await waitFor(() => expect(join()).toBeEnabled());
  return userEvent.setup();
}

describe("NetworkView", () => {
  it("marks a capability that only the API has a use for", async () => {
    registry.institutions[0].capabilities = ["CASH_DISPENSE", "STATUS_QUERY"];
    await open();

    expect(screen.getByText("CASH_DISPENSE · API only")).toBeInTheDocument();
    expect(screen.getByText("STATUS_QUERY", { selector: "span" })).toBeInTheDocument();
  });

  it("confirms a registration whose join fails, and retries the join alone", async () => {
    const user = await open();
    api.addNetworkMember.mockRejectedValueOnce(new Error("Join unavailable"));

    await user.click(register());
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "bank-c is registered. Joining sandbox failed: Join unavailable",
    );
    await waitFor(() => expect(picker()).toHaveValue("bank-c"));

    await waitFor(() => expect(join()).toBeEnabled());
    await user.click(join());
    await waitFor(() => expect(offered()).toEqual(["bank-b"]));
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
    expect(api.registerInstitution).toHaveBeenCalledOnce();
    expect(api.addNetworkMember.mock.calls).toEqual([
      ["sandbox", "bank-c"],
      ["sandbox", "bank-c"],
    ]);
  });

  it.each([
    ["after a registration", register, "bank-c", ["bank-b"]],
    ["on its own", join, "bank-b", []],
  ])("counts a join %s as done when only its reply was lost", async (_when, button, id, left) => {
    const user = await open();
    api.addNetworkMember.mockImplementationOnce(async () => {
      registry.memberIds.push(id);
      throw new TypeError("Failed to fetch");
    });

    await user.click(button());
    expect(await screen.findByText(id, { selector: "span" })).toBeInTheDocument();
    await waitFor(() =>
      expect(screen.queryByLabelText("Add registered participant:") ? offered() : []).toEqual(left),
    );
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
    expect(api.addNetworkMember).toHaveBeenCalledOnce();
  });

  it.each([
    ["after a registration", register],
    ["on its own", join],
  ])("keeps a join %s that fails after a switch out of the other network", async (_when, button) => {
    let select!: (networkId: string) => void;
    function Switching() {
      const [networkId, setNetworkId] = useState("sandbox");
      select = setNetworkId;
      return <NetworkView mode="live" networkId={networkId} />;
    }
    const { queryClient } = renderWithProviders(<Switching />);
    const members = () => 
      queryClient.getQueryCache().findAll({ queryKey: ["directory"] }).find((q) => q.queryKey.includes("sandbox"));
    await waitFor(() => expect(join()).toBeEnabled());
    let fail!: (reason: Error) => void;
    api.addNetworkMember.mockImplementationOnce(() => new Promise((_, reject) => (fail = reject)));
    await userEvent.setup().click(button());
    await waitFor(() => expect(api.addNetworkMember).toHaveBeenCalledOnce());

    act(() => select("other"));
    await screen.findByRole("button", { name: "Join other" });
    expect(members()?.state.isInvalidated).toBe(false);
    await act(async () => fail(new Error("Join unavailable")));

    // The network where the join began is read again, and a toast says what failed.
    await waitFor(() => expect(members()?.state.isInvalidated).toBe(true));
    expect(screen.getByText(/Join unavailable/)).toBeInTheDocument();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
    expect(picker()).toHaveValue("bank-b");
  });

  it("offers no join while the members can't be read", async () => {
    const user = await open();
    const readNetworks = api.listNetworks.getMockImplementation()!;
    api.addNetworkMember.mockImplementationOnce(async () => {
      registry.memberIds.push("bank-c");
      throw new TypeError("Failed to fetch");
    });
    api.listNetworks.mockRejectedValue(new TypeError("Failed to fetch"));

    await user.click(register());
    expect(await screen.findByRole("alert")).toHaveTextContent("bank-c may have joined");
    const readAgain = await screen.findByRole("button", { name: "Read members again" });
    expect(screen.queryByRole("button", { name: "Join sandbox" })).not.toBeInTheDocument();

    api.listNetworks.mockImplementation(readNetworks);
    await user.click(readAgain);
    await waitFor(() => expect(join()).toBeEnabled());
    expect(offered()).toEqual(["bank-b"]);
    expect(api.addNetworkMember).toHaveBeenCalledOnce();
  });

  it("doesn't offer a join to a suspended member, which the directory leaves out", async () => {
    registry.institutions.push(institution("bank-s", "SUSPENDED"));
    registry.memberIds.push("bank-s");
    await open();

    expect(offered()).toEqual(["bank-b"]);
  });

  it("keeps the way to a token open when the join is refused after a registration", async () => {
    const user = await open();
    api.addNetworkMember.mockRejectedValueOnce(
      Object.assign(new Error("Unauthorized"), { status: 401, code: "HTTP_401" }),
    );

    await user.click(register());
    expect(await screen.findByRole("alert")).toHaveTextContent(
      /bank-c is registered\. Joining sandbox failed: Read-Only Mode \(401 HTTP_401\)/,
    );
  });
});
