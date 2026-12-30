// @vitest-environment jsdom
import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { VirtualClockWidget } from "./VirtualClockWidget";

vi.mock("@tanstack/react-query", () => ({
  useQuery: () => ({
    data: {
      virtualNow: "2026-01-08T12:00:00Z",
      baseline: "2026-01-01T00:00:00Z",
      controlEnabled: true,
      provenance: "SYNTHETIC",
    },
    isError: false,
  }),
  useMutation: () => ({ mutate: vi.fn(), isPending: false }),
  useQueryClient: () => ({ invalidateQueries: vi.fn() }),
}));

vi.mock("@/api/FinSimApiContext", () => ({
  useFinSimApi: () => ({ api: {}, mode: "demo", apiBaseUrl: "" }),
}));

vi.mock("@/components/shared/Toast", () => ({
  useToast: () => ({ showToast: vi.fn() }),
}));

afterEach(() => cleanup());

describe("VirtualClockWidget", () => {
  it("includes the visible clock text in the button accessible name", () => {
    render(<VirtualClockWidget mode="demo" apiBaseUrl="" />);
    const button = screen.getByRole("button", { name: /Virtual/ });
    expect(button.textContent).toContain("Virtual");
    expect(button.getAttribute("aria-label")).toBeNull();
    expect(screen.getByRole("button", { name: /2026/ })).toBe(button);
  });
});
