import { type ClassValue, clsx } from "clsx";
import { twMerge } from "tailwind-merge";

export function cn(...inputs: ClassValue[]) {
  return twMerge(clsx(inputs));
}

export function generateIdempotencyKey(prefix = "tx"): string {
  const rand = Math.random().toString(36).slice(2, 10);
  return `${prefix}-${Date.now().toString(36)}-${rand}`;
}

/** The UTC time of day of an instant (`10:00:00.250Z`), whatever the zone of the browser. */
export function formatTimestamp(iso: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  return d.toISOString().split("T")[1];
}

const DECIMAL_AMOUNT_REGEX = /^(-?)(\d+)(?:\.(\d+))?$/;

/**
 * Formats a decimal money string without converting through IEEE-754 `Number()`,
 * preserving 2..8 significant fractional digits and adding thousands separators.
 */
export function formatMoney(amount: string, currency: string): string {
  const trimmed = amount.trim();
  const match = DECIMAL_AMOUNT_REGEX.exec(trimmed);
  if (!match) {
    return `${amount} ${currency}`;
  }

  const [, sign, rawInt, rawFrac = ""] = match;
  const normalizedInt = rawInt.replace(/^0+(?=\d)/, "");
  const groupedInt = normalizedInt.replace(/\B(?=(\d{3})+(?!\d))/g, ",");

  const trimmedFrac = rawFrac.slice(0, 8).replace(/0+$/, "");
  const formattedFrac =
    trimmedFrac.length <= 2 ? trimmedFrac.padEnd(2, "0") : trimmedFrac;

  const isAllZero = normalizedInt === "0" && /^0*$/.test(trimmedFrac);
  const effectiveSign = isAllZero ? "" : sign;

  return `${currency} ${effectiveSign}${groupedInt}.${formattedFrac}`;
}

export function quoteCliArg(value: string): string {
  if (/^[A-Za-z0-9_.:/=-]+$/.test(value)) {
    return value;
  }
  return `'${value.replace(/'/g, `'\\''`)}'`;
}

export function buildTraceCliCommand(transactionId: string, apiBaseUrl = ""): string {
  const trimmedBase = apiBaseUrl.trim().replace(/\/+$/, "");
  const baseFlag = trimmedBase ? ` --finsim ${quoteCliArg(trimmedBase)}` : "";
  return `finsim trace ${quoteCliArg(transactionId)}${baseFlag}`;
}

export function buildTransferCliCommand(params: {
  networkId: string;
  fromInst: string;
  fromAcc: string;
  toInst: string;
  toAcc: string;
  amount: string;
  currency: string;
  reference: string;
  idempotencyKey?: string;
  apiBaseUrl?: string;
}): string {
  const parts = [
    "finsim transfer",
    `--network ${quoteCliArg(params.networkId)}`,
    `--from ${quoteCliArg(`${params.fromInst}:${params.fromAcc}`)}`,
    `--to ${quoteCliArg(`${params.toInst}:${params.toAcc}`)}`,
    `--amount ${quoteCliArg(params.amount)}`,
    `--currency ${quoteCliArg(params.currency)}`,
  ];
  if (params.reference.trim()) {
    parts.push(`--reference ${quoteCliArg(params.reference)}`);
  }
  if (params.idempotencyKey?.trim()) {
    parts.push(`--idempotency-key ${quoteCliArg(params.idempotencyKey.trim())}`);
  }
  const trimmedBase = params.apiBaseUrl?.trim().replace(/\/+$/, "") ?? "";
  if (trimmedBase) {
    parts.push(`--finsim ${quoteCliArg(trimmedBase)}`);
  }
  return parts.join(" ");
}
