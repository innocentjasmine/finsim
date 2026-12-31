import type { TransferResponse } from "@/api/types";
import type { ToastType } from "@/components/shared/Toast";

/** The toast after a resolve. The server answers 200 for a transfer that stays UNKNOWN or ends REJECTED too. */
export function resolveOutcome(transfer: TransferResponse): [message: string, type: ToastType] {
  const { transactionId, state, reasonCode, needsManualReview } = transfer;
  const name = `Transfer ${transactionId}`;
  if (state === "COMPLETED") return [`${name} resolved (${state})`, "success"];
  if (state === "REJECTED") {
    return [`${name} was rejected${reasonCode ? ` (${reasonCode})` : ""}`, "error"];
  }
  if (state !== "UNKNOWN") return [`${name} state: ${state}`, "info"];
  return [
    needsManualReview
      ? `${name} is still UNKNOWN and needs manual review`
      : `${name} is still UNKNOWN. Resolve it again later.`,
    "warning",
  ];
}
