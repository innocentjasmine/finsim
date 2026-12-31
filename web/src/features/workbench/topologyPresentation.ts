import type { FaultRuleDto, FaultType, Institution, TransferResponse } from "@/api/types";
import { formatMoney } from "@/lib/utils";

export function findTimeoutFaultForTarget(
  faults: FaultRuleDto[],
  target: string,
): FaultRuleDto | undefined {
  return faults.find((fault) => fault.target === target && fault.type === "TIMEOUT");
}

export function summarizeFaultTypes(faults: FaultRuleDto[]): { type: FaultType; count: number }[] {
  const counts = new Map<FaultType, number>();
  for (const fault of faults) counts.set(fault.type, (counts.get(fault.type) ?? 0) + 1);
  return Array.from(counts, ([type, count]) => ({ type, count }));
}

export interface StatusPillInfo {
  text: string;
  variant: "success" | "warning" | "error" | "info";
}

export interface ParticipantVisualState {
  isSource: boolean;
  isDest: boolean;
  debitFailed: boolean;
  statusPills: StatusPillInfo[];
  edgeLabel: string | undefined;
  strokeColor: string;
}

// Demo stage names are uppercase, Live ones lowercase.
const DEBIT_STAGES = ["DEBIT_LEG", "debit_source"];
const CREDIT_STAGES = ["CREDIT_LEG", "credit_destination", "query_credit", "resolve_credit"];
const RESOLUTION_STAGES = ["RESOLUTION", "resolve", "resolve_credit"];
const REVERSAL_STAGES = ["REVERSAL", "resolve_reversal"];
// The server rejects here before it asks a participant for anything. The Demo refuses such a request instead.
const ROUTING_STAGE = "validate_routing";

/** How far the legs of a transfer came. */
function legProgress(transfer: TransferResponse | null) {
  const stage = transfer?.currentStage ?? "";
  const reversal = REVERSAL_STAGES.includes(stage);
  // The pending action says which leg is open: after a resolve the stage alone does not.
  const unknownLeg =
    transfer?.state !== "UNKNOWN"
      ? null
      : transfer.pendingAction === "REVERSE_DEBIT"
        ? "REVERSAL"
        : transfer.pendingAction === "NONE" && !CREDIT_STAGES.includes(stage)
          ? "DEBIT"
          : "CREDIT";
  const debitRejected =
    transfer?.state === "REJECTED" &&
    (DEBIT_STAGES.includes(stage) ||
      (RESOLUTION_STAGES.includes(stage) && transfer.emittedBy !== "DESTINATION"));
  return {
    neverSent: transfer?.state === "REJECTED" && stage === ROUTING_STAGE,
    unknownLeg,
    reversal,
    debitFailed: debitRejected || unknownLeg === "DEBIT",
    running:
      transfer !== null &&
      ["CREATED", "ACCEPTED", "IN_PROGRESS"].includes(transfer.state) &&
      !CREDIT_STAGES.includes(stage),
  };
}

const neutralStroke = (isDark: boolean) => (isDark ? "#2e423b" : "#b6bfb4");

export function computeParticipantVisualState(
  institutionId: string,
  activeTransfer: TransferResponse | null,
  isDark: boolean,
): ParticipantVisualState {
  const isSource = activeTransfer?.from.institutionId === institutionId;
  const isDest = activeTransfer?.to.institutionId === institutionId;
  const isSelfTransfer = isSource && isDest;

  const { neverSent, debitFailed, reversal, unknownLeg, running } = legProgress(activeTransfer);
  if (neverSent) {
    const statusPills: StatusPillInfo[] = [];
    if (isSource) statusPills.push({ text: "DEBIT NOT SENT", variant: "info" });
    if (isDest) statusPills.push({ text: "CREDIT NOT SENT", variant: "info" });
    return {
      isSource,
      isDest,
      debitFailed,
      statusPills,
      edgeLabel: undefined,
      strokeColor: neutralStroke(isDark),
    };
  }
  const isResolutionStage = RESOLUTION_STAGES.includes(activeTransfer?.currentStage ?? "");

  const statusPills: StatusPillInfo[] = [];

  if (activeTransfer) {
    if (isSource) {
      if (unknownLeg === "DEBIT") {
        statusPills.push({ text: "DEBIT TIMEOUT", variant: "warning" });
      } else if (unknownLeg === "REVERSAL") {
        statusPills.push({ text: "REVERSAL UNKNOWN", variant: "warning" });
      } else if (debitFailed) {
        statusPills.push({ text: "DEBIT REJECTED", variant: "error" });
      } else if (activeTransfer.state === "REJECTED" && reversal) {
        statusPills.push({ text: "DEBIT REVERSED", variant: "info" });
      } else if (running) {
        statusPills.push({ text: "IN PROGRESS", variant: "info" });
      } else {
        statusPills.push({ text: "DEBIT OK", variant: "success" });
      }
    }

    if (isDest && !debitFailed) {
      if (isResolutionStage && activeTransfer.state === "COMPLETED") {
        statusPills.push({ text: "RESOLVED", variant: "success" });
      } else if (unknownLeg === "CREDIT") {
        statusPills.push({ text: "CREDIT TIMEOUT", variant: "warning" });
      } else if (activeTransfer.state === "COMPLETED") {
        statusPills.push({ text: "CREDIT OK", variant: "success" });
      } else if (activeTransfer.state === "REJECTED" || unknownLeg === "REVERSAL") {
        statusPills.push({ text: "CREDIT REJECTED", variant: "error" });
      } else if (
        activeTransfer.state === "IN_PROGRESS" ||
        activeTransfer.state === "ACCEPTED"
      ) {
        statusPills.push({ text: "IN PROGRESS", variant: "info" });
      }
    }
  }

  let edgeLabel: string | undefined;
  if (isSelfTransfer) {
    edgeLabel = debitFailed ? "DEBIT" : "DEBIT / CREDIT";
  } else if (isSource) {
    edgeLabel = "DEBIT";
  } else if (isDest && !debitFailed) {
    edgeLabel = "CREDIT";
  }

  const strokeColor =
    isSource && (unknownLeg === "DEBIT" || unknownLeg === "REVERSAL")
      ? "#f59e0b"
      : isSource && activeTransfer?.state === "REJECTED" && debitFailed
        ? "#f43f5e"
        : isDest && unknownLeg === "CREDIT"
          ? "#f59e0b"
          : isDest && !debitFailed && (activeTransfer?.state === "REJECTED" || unknownLeg === "REVERSAL")
            ? "#f43f5e"
            : isSource || (isDest && !debitFailed)
              ? "#10b981"
              : neutralStroke(isDark);

  return {
    isSource,
    isDest,
    debitFailed,
    statusPills,
    edgeLabel,
    strokeColor,
  };
}

function pendingRecovery(transfer: TransferResponse): string {
  const { from, to, needsManualReview } = transfer;
  const step = {
    DEBIT: `the debit at ${from.institutionId} must be checked`,
    CREDIT: `the credit at ${to.institutionId} must be confirmed`,
    REVERSAL: `the debit at ${from.institutionId} must be reversed`,
  }[legProgress(transfer).unknownLeg ?? "CREDIT"];
  return `Recovery is pending: ${step}.${needsManualReview ? " Manual review is needed." : ""}`;
}

/** The graph in words: its lines, and the legs of the shown transfer in the order the money moves. */
export function describeTopology(
  participants: Institution[],
  transfer: TransferResponse | null,
): string {
  const ids = participants.map((participant) => participant.id);
  const sentences = [
    ids.length > 0
      ? `The FinSim Switch connects ${ids.join(", ")}.`
      : "No institutions are connected to the FinSim Switch.",
  ];
  if (!transfer) return `${sentences[0]} No transfer is shown.`;

  const { from, to, money, transactionId, state } = transfer;
  sentences.push(
    `Transfer ${transactionId} is for ${formatMoney(money.amount, money.currency)} from ${from.institutionId} ${from.accountReference} to ${to.institutionId} ${to.accountReference}.`,
    `State: ${state}.`,
  );
  if (legProgress(transfer).neverSent) {
    sentences.push("Transfer rejected before dispatch. No debit or credit was attempted.");
    return sentences.join(" ");
  }
  for (const id of new Set([from.institutionId, to.institutionId])) {
    const { statusPills } = computeParticipantVisualState(id, transfer, false);
    if (statusPills.length > 0) {
      sentences.push(`${id}: ${statusPills.map((pill) => pill.text).join(", ")}.`);
    }
  }
  if (state === "UNKNOWN") sentences.push(pendingRecovery(transfer));
  return sentences.join(" ");
}
