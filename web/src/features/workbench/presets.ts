import type { FaultRuleDto, TransferResponse } from "@/api/types";

export interface WorkbenchPreset {
  label: string;
  /** The one rule the preset adds before its transfer and removes after it. */
  rule?: FaultRuleDto;
  amount: string;
  reference: string;
  keyPrefix: string;
  outcome: (transfer: TransferResponse) => [message: string, type: "success" | "warning" | "info"];
}

export const PRESET_FROM = { institutionId: "bank-a", accountReference: "ACC-1" };
export const PRESET_TO = { institutionId: "bank-b", accountReference: "ACC-2" };

const unknownOr =
  (unknown: string): WorkbenchPreset["outcome"] =>
  (tx) =>
    tx.state === "UNKNOWN"
      ? [`Transfer ${tx.transactionId} ${unknown}`, "warning"]
      : [`Transfer ${tx.transactionId} finished with state ${tx.state}`, "info"];

export const HAPPY_PATH: WorkbenchPreset = {
  label: "Happy Path ($100)",
  amount: "100.00",
  reference: "HAPPY-PATH",
  keyPrefix: "happy",
  outcome: (tx) => [`Transfer ${tx.transactionId} completed ($100.00)`, "success"],
};

export const TIMEOUT: WorkbenchPreset = {
  label: "Timeout → UNKNOWN ($50)",
  rule: { target: "bank-b", type: "TIMEOUT", times: 1, probability: 1.0 },
  amount: "50.00",
  reference: "TIMEOUT-DEMO",
  keyPrefix: "chaos",
  outcome: unknownOr("hit UNKNOWN state (reconciliation required)"),
};

export const DUPLICATE_DELIVERY: WorkbenchPreset = {
  label: "Duplicate Delivery ($25)",
  rule: { target: "bank-b", type: "DUPLICATE_DELIVERY", times: 1, probability: 1.0 },
  amount: "25.00",
  reference: "DUP-DELIVERY",
  keyPrefix: "dup",
  outcome: (tx) => [
    `Transfer ${tx.transactionId} completed ($25.00) with duplicate delivery verified`,
    "success",
  ],
};

export const LOST_ACK: WorkbenchPreset = {
  label: "Lost Ack After Processing ($50)",
  rule: {
    target: "bank-b",
    type: "TIMEOUT",
    stage: "CREDIT",
    behavior: "RESPONSE_LOST_AFTER_PROCESSING",
    times: 1,
    probability: 1.0,
  },
  amount: "50.00",
  reference: "LOST-ACK-DEMO",
  keyPrefix: "lostack",
  outcome: unknownOr(
    "entered UNKNOWN after lost CREDIT ACK — click Resolve Transfer to confirm without double-crediting",
  ),
};

/** The rules that could change what a preset shows: those on either bank of its transfer. */
export function rulesInTheWay(rules: FaultRuleDto[], ownFaultId?: string): FaultRuleDto[] {
  const banks = [PRESET_FROM.institutionId, PRESET_TO.institutionId];
  return rules.filter(
    (rule) => rule.faultId !== ownFaultId && banks.includes(rule.target.trim().toLowerCase()),
  );
}

export function describeRule({ type, target, stage }: FaultRuleDto): string {
  return `${type} on ${target}${stage ? ` at ${stage}` : ""}`;
}
