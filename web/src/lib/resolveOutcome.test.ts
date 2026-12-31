import { expect, it } from "vitest";
import type { TransferResponse } from "@/api/types";
import { resolveOutcome } from "@/lib/resolveOutcome";

it.each([
  [{ state: "COMPLETED" }, "Transfer tx-1 resolved (COMPLETED)", "success"],
  [{ state: "UNKNOWN" }, "Transfer tx-1 is still UNKNOWN. Resolve it again later.", "warning"],
  [
    { state: "UNKNOWN", needsManualReview: true },
    "Transfer tx-1 is still UNKNOWN and needs manual review",
    "warning",
  ],
  [{ state: "REJECTED", reasonCode: "AC04" }, "Transfer tx-1 was rejected (AC04)", "error"],
  [{ state: "IN_PROGRESS" }, "Transfer tx-1 state: IN_PROGRESS", "info"],
])("tells the outcome of a resolve by its state (%o)", (overrides, message, type) => {
  const transfer = { transactionId: "tx-1", needsManualReview: false, reasonCode: null, ...overrides };
  expect(resolveOutcome(transfer as TransferResponse)).toEqual([message, type]);
});
