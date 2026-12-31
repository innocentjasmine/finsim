// @vitest-environment jsdom
import { cleanup, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/renderWithProviders";
import { FaultsView } from "./FaultsView";

const { api } = vi.hoisted(() => ({
  api: {
    listFaults: vi.fn(),
    listInstitutions: vi.fn(),
    addFault: vi.fn(),
    deleteFault: vi.fn(),
    clearFaults: vi.fn(),
  },
}));

vi.mock("@/api/client", () => ({
  createFinSimApi: () => api,
  getStoredOperatorToken: () => null,
}));

beforeEach(() => {
  vi.clearAllMocks();
  api.listFaults.mockResolvedValue([]);
  api.listInstitutions.mockResolvedValue([{ id: "bank-a" }, { id: "bank-b" }]);
  api.addFault.mockResolvedValue({ faultId: "fault-new" });
  api.deleteFault.mockResolvedValue(undefined);
  api.clearFaults.mockResolvedValue(undefined);
});

afterEach(() => cleanup());

describe("FaultsView", () => {
  it("adds and removes a fault rule", async () => {
    const user = userEvent.setup();
    api.listFaults.mockResolvedValueOnce([]).mockResolvedValueOnce([
      { faultId: "fault-new", target: "bank-b", type: "TIMEOUT", times: 1, probability: 1 },
    ]);
    renderWithProviders(<FaultsView mode="live" />);

    const targetSelect = await screen.findByLabelText<HTMLSelectElement>("Target Institution");
    await screen.findByRole("option", { name: "bank-b" });
    await user.selectOptions(targetSelect, "bank-b");
    const sendBtn = screen.getByRole("button", { name: "Inject Fault Rule" });
    await waitFor(() => expect(sendBtn).toBeEnabled());
    await user.click(sendBtn);
    await waitFor(() =>
      expect(api.addFault).toHaveBeenCalledWith(
        expect.objectContaining({ target: "bank-b", type: "TIMEOUT", times: 1 }),
      ),
    );
    await user.click(await screen.findByRole("button", { name: "Remove" }));
    expect(api.deleteFault).toHaveBeenCalledWith("fault-new");
  });

  it.each([
    ["9007199254740992", "one above the safe range"],
    ["-9007199254740992", "one below the safe range"],
    ["9007199254740993", "an integer that Number() rounds"],
    ["1.0000000000000001", "a fraction that Number() rounds to 1"],
    ["42.0", "a decimal point"],
    ["1e3", "an exponent"],
    ["1-2", "text that isn't a number, which a number input reports as empty"],
  ])("rejects the seed %s before posting: %s", async (text) => {
    const user = userEvent.setup();
    renderWithProviders(<FaultsView mode="live" />);

    await user.type(screen.getByLabelText(/PRNG Seed/), text);
    const sendBtn = screen.getByRole("button", { name: "Inject Fault Rule" });
    await waitFor(() => expect(sendBtn).toBeEnabled());
    await user.click(sendBtn);

    await waitFor(() => expect(screen.queryByRole("alert")).toHaveTextContent("safe range"));
    expect(screen.getByRole("alert")).toHaveTextContent(`"${text}"`);
    expect(api.addFault).not.toHaveBeenCalled();
  });

  it.each([
    ["9007199254740991", 9007199254740991],
    ["-9007199254740991", -9007199254740991],
    ["0", 0],
    ["  42 ", 42],
    ["", undefined],
  ])("posts the seed %j as it was typed", async (text, seed) => {
    const user = userEvent.setup();
    renderWithProviders(<FaultsView mode="live" />);

    if (text) await user.type(screen.getByLabelText(/PRNG Seed/), text);
    const sendBtn = screen.getByRole("button", { name: "Inject Fault Rule" });
    await waitFor(() => expect(sendBtn).toBeEnabled());
    await user.click(sendBtn);

    await waitFor(() => expect(api.addFault).toHaveBeenCalledOnce());
    expect(api.addFault.mock.calls[0]?.[0].seed).toBe(seed);
  });

  it("clears successfully when a single-use fault expires after the list was loaded", async () => {
    const user = userEvent.setup();
    let serverFaults = [
      { faultId: "single-use", target: "bank-b", type: "TIMEOUT" as const, times: 1 },
    ];
    let releaseClear: (() => void) | undefined;
    api.listFaults.mockImplementation(async () => serverFaults);
    api.clearFaults.mockImplementationOnce(
      () => new Promise<void>((resolve) => { releaseClear = resolve; }),
    );
    renderWithProviders(<FaultsView mode="live" />);

    await user.click(await screen.findByRole("button", { name: "Clear All" }));
    await waitFor(() => expect(api.clearFaults).toHaveBeenCalledOnce());
    // The one-shot fault may be consumed while this view still displays its cached rule.
    serverFaults = [];
    releaseClear?.();
    expect(await screen.findByText(/No active faults/)).toBeInTheDocument();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  it("submits only the visible institution from a custom directory (#351)", async () => {
    const user = userEvent.setup();
    api.listInstitutions.mockResolvedValue([{ id: "bank-2" }, { id: "bank-3" }]);
    renderWithProviders(<FaultsView mode="live" />);

    const targetSelect = await screen.findByLabelText<HTMLSelectElement>("Target Institution");
    await waitFor(() => expect(targetSelect).toBeEnabled());
    expect(targetSelect).toHaveValue("bank-2");
    expect([...targetSelect.options].map((o) => o.value)).toEqual(["bank-2", "bank-3"]);

    const sendBtn = screen.getByRole("button", { name: "Inject Fault Rule" });
    await waitFor(() => expect(sendBtn).toBeEnabled());
    await user.click(sendBtn);
    await waitFor(() => expect(api.addFault).toHaveBeenCalledOnce());
    expect(api.addFault.mock.calls[0]?.[0].target).toBe("bank-2");
  });

  it("disables fault target selection and submission on loading, empty, and 503 discovery (#351)", async () => {
    // Loading state
    let resolveLoading!: (value: { id: string }[]) => void;
    api.listInstitutions.mockImplementationOnce(
      () => new Promise((resolve) => { resolveLoading = resolve; }),
    );
    const loadingView = renderWithProviders(<FaultsView mode="live" />);
    const loadingSelect = loadingView.getByLabelText("Target Institution") as HTMLSelectElement;
    expect(loadingSelect).toBeDisabled();
    expect(loadingSelect.options[0].textContent).toMatch(/Loading/);
    expect(loadingView.getByRole("button", { name: "Inject Fault Rule" })).toBeDisabled();
    resolveLoading([]);
    loadingView.unmount();

    // Empty state
    api.listInstitutions.mockResolvedValueOnce([]);
    const emptyView = renderWithProviders(<FaultsView mode="live" />);
    await waitFor(() =>
      expect(
        (emptyView.getByLabelText("Target Institution") as HTMLSelectElement).options[0]
          .textContent,
      ).toMatch(/No registered institutions/),
    );
    expect(emptyView.getByRole("button", { name: "Inject Fault Rule" })).toBeDisabled();
    emptyView.unmount();

    // 503 error state
    api.listInstitutions.mockRejectedValueOnce(
      Object.assign(new Error("Service Unavailable"), { status: 503 }),
    );
    const errorView = renderWithProviders(<FaultsView mode="live" />);
    expect(await errorView.findByText(/Could not load registered institutions/)).toBeInTheDocument();
    const errorSelect = errorView.getByLabelText("Target Institution") as HTMLSelectElement;
    expect(errorSelect).toBeDisabled();
    expect(errorSelect.options[0].textContent).toMatch(/Institutions unavailable/);
    expect(errorView.getByRole("button", { name: "Inject Fault Rule" })).toBeDisabled();
    expect(api.addFault).not.toHaveBeenCalled();
  });

  it("allows targeting ATM participants and drops removed targets on refetch (#351)", async () => {
    const user = userEvent.setup();
    api.listInstitutions.mockResolvedValueOnce([
      { id: "bank-2", type: "BANK" },
      { id: "atm-01", type: "ATM" },
    ]);
    const { queryClient } = renderWithProviders(<FaultsView mode="live" />);

    const targetSelect = await screen.findByLabelText<HTMLSelectElement>("Target Institution");
    await waitFor(() => expect(targetSelect).toBeEnabled());
    await user.selectOptions(targetSelect, "atm-01");
    expect(targetSelect).toHaveValue("atm-01");

    const sendBtn = screen.getByRole("button", { name: "Inject Fault Rule" });
    await waitFor(() => expect(sendBtn).toBeEnabled());
    await user.click(sendBtn);
    await waitFor(() => expect(api.addFault).toHaveBeenCalledWith(expect.objectContaining({ target: "atm-01" })));

    // Simulate member removal on next fetch
    api.listInstitutions.mockResolvedValueOnce([{ id: "bank-2", type: "BANK" }]);
    await queryClient.invalidateQueries({ queryKey: ["institutions"] });
    await waitFor(() => expect(targetSelect).toHaveValue("bank-2"));
    expect([...targetSelect.options].map((o) => o.value)).toEqual(["bank-2"]);
  });
});
