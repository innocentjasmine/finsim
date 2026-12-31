import type {
  AdvanceClockRequest,
  AdvanceClockResponse,
  Capability,
  CreateTransferRequest,
  FaultBehavior,
  FaultRuleDto,
  FaultStage,
  Institution,
  InstitutionType,
  Network,
  NetworkDirectory,
  RegisterInstitutionRequest,
  TraceEventDto,
  TraceResponse,
  TransferResponse,
  TransferListOptions,
  TransferPage,
  VirtualClockState,
} from "@/api/types";
import { parsePositiveIsoDurationMs } from "@/components/clock/virtualClockUtils";

const SUPPORTED_FAULT_STAGES = new Set<string>([
  "DEBIT",
  "DEBIT_SOURCE",
  "CREDIT",
  "CREDIT_DESTINATION",
  "RESOLVE_CREDIT",
  "REVERSAL",
  "RESOLVE_REVERSAL",
]);

const STAGE_ALIASES: Record<string, "DEBIT" | "CREDIT" | "REVERSAL"> = {
  DEBIT: "DEBIT",
  DEBIT_SOURCE: "DEBIT",
  CREDIT: "CREDIT",
  CREDIT_DESTINATION: "CREDIT",
  RESOLVE_CREDIT: "CREDIT",
  REVERSAL: "REVERSAL",
  RESOLVE_REVERSAL: "REVERSAL",
};

const SUPPORTED_INSTITUTION_TYPES = new Set<InstitutionType>([
  "BANK",
  "MERCHANT",
  "PAYMENT_GATEWAY",
  "CUSTOM",
]);

const SUPPORTED_CAPABILITIES = new Set<Capability>([
  "ACCOUNT_DEBIT",
  "ACCOUNT_CREDIT",
  "STATUS_QUERY",
]);

const SLUG_PATTERN = /^[a-z0-9][a-z0-9-]{1,62}$/;
const CURRENCY_PATTERN = /^[A-Z]{3}$/;
const AMOUNT_PATTERN = /^\d+(\.\d{1,8})?$/;
const SCALE = 8;
const SCALE_FACTOR = 100_000_000n;
const MAX_EXCLUSIVE_AMOUNT_SCALED = 100_000_000_000_000n * SCALE_FACTOR; // < 10^14 (NUMERIC(22, 8))
const MAX_IDENTIFIER_LENGTH = 64;
const MAX_REFERENCE_LENGTH = 140;

type DemoExecutionStage =
  | "DEBIT_SOURCE"
  | "CREDIT_DESTINATION"
  | "RESOLVE_CREDIT"
  | "REVERSAL"
  | "RESOLVE_REVERSAL";

export interface DemoAccount {
  balanceScaled: bigint;
  currency: string;
  closed: boolean;
}

export interface DemoAccountView {
  balance: string;
  currency: string;
  closed: boolean;
}

const DEMO_VIRTUAL_EPOCH_MS = Date.UTC(2026, 0, 1, 0, 0, 0);

export class DemoApiError extends Error {
  readonly status: number;
  readonly code: string;

  constructor(status: number, code: string, message: string) {
    super(message);
    this.status = status;
    this.code = code;
  }
}

export type DemoStatusQueryOverride =
  | { kind: "UNAVAILABLE"; message?: string; once?: boolean }
  | { kind: "ACCEPTED"; once?: boolean }
  | { kind: "REJECTED"; reasonCode: string; message?: string; once?: boolean };

export type DemoPaymentPostOverride =
  | { kind: "ACCEPTED"; once?: boolean }
  | { kind: "REJECTED"; reasonCode: string; message?: string; once?: boolean };

interface DemoState {
  institutions: Institution[];
  networks: Network[];
  faults: FaultRuleDto[];
  prngs: Map<string, () => number>;
  transfers: Map<string, TransferResponse>;
  traces: Map<string, TraceEventDto[]>;
  appliedLegs: Map<string, Set<"DEBIT" | "CREDIT" | "REVERSAL">>;
  rejectedLegs: Map<string, { reasonCode: string; message: string }>;
  rejectedReversals: Map<string, { reasonCode: string; message: string }>;
  pendingRejectionReasons: Map<string, string>;
  statusQueryOverrides: Map<string, DemoStatusQueryOverride>;
  paymentPostOverrides: Map<string, DemoPaymentPostOverride>;
  idempotencyIndex: Map<string, { fingerprint: string; transactionId: string }>;
  accounts: Map<string, DemoAccount>;
  seq: number;
  faultSeq: number;
  virtualOffsetMs: number;
  changed: boolean;
}

function createInitialState(): DemoState {
  const institutions: Institution[] = [
    {
      id: "bank-a",
      name: "Synthetic Bank A",
      type: "BANK",
      baseUrl: "http://localhost:9001",
      capabilities: ["ACCOUNT_DEBIT", "ACCOUNT_CREDIT", "STATUS_QUERY"],
      status: "ACTIVE",
      provenance: "SYNTHETIC",
    },
    {
      id: "bank-b",
      name: "Synthetic Bank B",
      type: "BANK",
      baseUrl: "http://localhost:9002",
      capabilities: ["ACCOUNT_DEBIT", "ACCOUNT_CREDIT", "STATUS_QUERY"],
      status: "ACTIVE",
      provenance: "SYNTHETIC",
    },
  ];

  const networks: Network[] = [
    {
      id: "sandbox",
      name: "FinSim Sandbox Network",
      currencies: ["USD"],
      memberIds: ["bank-a", "bank-b"],
      scheme: { id: "sandbox-v1", workflow: "wf.transfer.v1" },
      provenance: "SYNTHETIC",
    },
  ];

  const accounts = new Map<string, DemoAccount>([
    ["bank-a:ACC-1", { balanceScaled: 1000n * SCALE_FACTOR, currency: "USD", closed: false }],
    ["bank-a:ACC-2", { balanceScaled: 500n * SCALE_FACTOR, currency: "USD", closed: false }],
    ["bank-a:ACC-CLOSED", { balanceScaled: 0n, currency: "USD", closed: true }],
    ["bank-a:ACC-EUR", { balanceScaled: 0n, currency: "EUR", closed: false }],
    ["bank-b:ACC-1", { balanceScaled: 1000n * SCALE_FACTOR, currency: "USD", closed: false }],
    ["bank-b:ACC-2", { balanceScaled: 500n * SCALE_FACTOR, currency: "USD", closed: false }],
    ["bank-b:ACC-CLOSED", { balanceScaled: 0n, currency: "USD", closed: true }],
    ["bank-b:ACC-EUR", { balanceScaled: 0n, currency: "EUR", closed: false }],
  ]);

  return {
    institutions,
    networks,
    faults: [],
    prngs: new Map(),
    transfers: new Map(),
    traces: new Map(),
    appliedLegs: new Map(),
    rejectedLegs: new Map(),
    rejectedReversals: new Map(),
    pendingRejectionReasons: new Map(),
    statusQueryOverrides: new Map(),
    paymentPostOverrides: new Map(),
    idempotencyIndex: new Map(),
    accounts,
    seq: 1,
    faultSeq: 1,
    virtualOffsetMs: 0,
    changed: false,
  };
}

let state: DemoState = createInitialState();

export function resetDemoEngine(): void {
  state = createInitialState();
}

/** Whether a reset would lose anything: a payment, a fault rule, a member or clock time. */
export function hasDemoChanges(): boolean {
  return state.changed;
}

/**
 * Binds a change to the state it was requested in. If a reset replaces that state before the
 * change runs, it is rejected instead of being applied to the new state.
 */
export function bindDemoChange<T>(change: () => T): () => T {
  const requestedIn = state;
  return () => {
    if (state !== requestedIn) {
      throw new DemoApiError(409, "DEMO_RESET", "Demo was reset before this change ran.");
    }
    const result = change();
    state.changed = true;
    return result;
  };
}

export function setDemoStatusQueryOverride(
  institutionId: string,
  transactionId: string,
  leg: "DEBIT" | "CREDIT",
  override: DemoStatusQueryOverride | null,
): void {
  const key = `${institutionId}:${transactionId}:${leg}`;
  if (override === null) {
    state.statusQueryOverrides.delete(key);
  } else {
    state.statusQueryOverrides.set(key, override);
  }
}

export function setDemoPaymentPostOverride(
  institutionId: string,
  idempotencyKey: string,
  leg: "DEBIT" | "CREDIT",
  override: DemoPaymentPostOverride | null,
): void {
  const key = `${institutionId}:${idempotencyKey}:${leg}`;
  if (override === null) {
    state.paymentPostOverrides.delete(key);
  } else {
    state.paymentPostOverrides.set(key, override);
  }
}

function consumeStatusQueryOverride(
  institutionId: string,
  transactionId: string,
  leg: "DEBIT" | "CREDIT",
): DemoStatusQueryOverride | null {
  const key = `${institutionId}:${transactionId}:${leg}`;
  const existing = state.statusQueryOverrides.get(key) ?? null;
  if (existing?.once) {
    state.statusQueryOverrides.delete(key);
  }
  return existing;
}

function consumePaymentPostOverride(
  institutionId: string,
  idempotencyKey: string,
  leg: "DEBIT" | "CREDIT",
): DemoPaymentPostOverride | null {
  const key = `${institutionId}:${idempotencyKey}:${leg}`;
  const existing = state.paymentPostOverrides.get(key) ?? null;
  if (existing?.once) {
    state.paymentPostOverrides.delete(key);
  }
  return existing;
}

export function getDemoBalances(): Record<string, number> {
  const balances: Record<string, number> = {};
  for (const [key, acct] of state.accounts.entries()) {
    if (!acct.closed && acct.currency === "USD") {
      balances[key] = scaledToNumber(acct.balanceScaled);
    }
  }
  return balances;
}

export function getDemoAccounts(): Record<string, DemoAccountView> {
  const result: Record<string, DemoAccountView> = {};
  for (const [key, acct] of state.accounts.entries()) {
    result[key] = {
      balance: formatScaled(acct.balanceScaled),
      currency: acct.currency,
      closed: acct.closed,
    };
  }
  return result;
}

export function listDemoTransfers(): TransferResponse[] {
  return Array.from(state.transfers.values()).reverse();
}

function accountKey(inst: string, acc: string): string {
  return `${inst}:${acc}`;
}

/**
 * Times the events of one operation. Each step adds its simulated latency to `at`, which starts at
 * the wall clock, or at the transfer's last event when an earlier operation simulated past it.
 */
function simulatedTimeline(events: TraceEventDto[]): (ms: number) => {
  at: string;
  virtualAt: string;
} {
  const last = events[events.length - 1];
  let atMs = Math.max(Date.now(), last ? Date.parse(last.at) : 0);
  return (ms) => {
    atMs += ms;
    return { at: new Date(atMs).toISOString(), virtualAt: nextVirtualIso(ms) };
  };
}

function nextVirtualIso(deltaMs: number): string {
  state.virtualOffsetMs += deltaMs;
  return new Date(DEMO_VIRTUAL_EPOCH_MS + state.virtualOffsetMs).toISOString();
}

function parsePositiveScaledAmount(amountText: unknown): bigint {
  if (typeof amountText !== "string" || !AMOUNT_PATTERN.test(amountText)) {
    throw new DemoApiError(
      400,
      "INVALID_REQUEST",
      `amount must be a decimal string with up to ${SCALE} decimal places: ${String(amountText)}`,
    );
  }
  const [intPart, fracPart = ""] = amountText.split(".");
  const scaled = BigInt(intPart) * SCALE_FACTOR + BigInt(fracPart.padEnd(SCALE, "0"));
  if (scaled <= 0n) {
    throw new DemoApiError(400, "INVALID_REQUEST", "Transfer amount must be strictly positive.");
  }
  if (scaled >= MAX_EXCLUSIVE_AMOUNT_SCALED) {
    throw new DemoApiError(
      400,
      "INVALID_REQUEST",
      `amount exceeds maximum supported value (14 integer digits): ${amountText}`,
    );
  }
  return scaled;
}

function formatScaled(scaled: bigint): string {
  const sign = scaled < 0n ? "-" : "";
  const abs = scaled < 0n ? -scaled : scaled;
  const whole = abs / SCALE_FACTOR;
  const frac = (abs % SCALE_FACTOR).toString().padStart(SCALE, "0").replace(/0+$/, "");
  return `${sign}${whole}.${frac.padEnd(2, "0")}`;
}

function scaledToNumber(scaled: bigint): number {
  return Number(scaled) / Number(SCALE_FACTOR);
}

function normalizeBaseUrl(url: string): string {
  return url.trim().replace(/\/+$/, "");
}

function normalizeCapabilities(capabilities: Capability[]): Capability[] {
  return Array.from(new Set(capabilities)).sort();
}

function createSeededPrng(seed: number): () => number {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

function shouldTriggerFault(rule: FaultRuleDto): boolean {
  const prob = rule.probability ?? 1.0;
  if (prob >= 1.0) {
    return true;
  }
  if (prob <= 0.0) {
    return false;
  }
  if (rule.seed !== undefined && rule.seed !== null) {
    const key = rule.faultId ?? "";
    let prng = state.prngs.get(key);
    if (!prng) {
      prng = createSeededPrng(rule.seed);
      state.prngs.set(key, prng);
    }
    return prng() < prob;
  }
  return Math.random() < prob;
}

function markLegApplied(txId: string, leg: "DEBIT" | "CREDIT" | "REVERSAL"): void {
  const existing = state.appliedLegs.get(txId) ?? new Set<"DEBIT" | "CREDIT" | "REVERSAL">();
  existing.add(leg);
  state.appliedLegs.set(txId, existing);
}

function recordRejectedLeg(
  txId: string,
  leg: "DEBIT" | "CREDIT",
  reasonCode: string,
  message: string,
): void {
  state.rejectedLegs.set(`${txId}:${leg}`, { reasonCode, message });
}

function stageMatches(
  ruleStage: FaultStage | string | null | undefined,
  callStage: DemoExecutionStage,
): boolean {
  if (!ruleStage || !ruleStage.trim()) {
    return true;
  }
  const normalizedRule = ruleStage.trim().toUpperCase();
  const normalizedCall = callStage.trim().toUpperCase();
  if (normalizedRule === normalizedCall) {
    return true;
  }
  // Canonical aliases mirror FaultEvaluator.STAGE_ALIASES so DEBIT/CREDIT/REVERSAL match
  // both primary leg stages and their resolution sub-stages, while concrete stages stay exact.
  if (
    normalizedRule === "DEBIT" ||
    normalizedRule === "CREDIT" ||
    normalizedRule === "REVERSAL"
  ) {
    return STAGE_ALIASES[normalizedCall] === normalizedRule;
  }
  return false;
}

function consumeMatchingFault(
  target: string,
  executionStage: DemoExecutionStage,
): FaultRuleDto | null {
  for (let idx = 0; idx < state.faults.length; idx++) {
    const rule = state.faults[idx];
    if (
      rule.target.toLowerCase() !== target.toLowerCase() ||
      !stageMatches(rule.stage, executionStage)
    ) {
      continue;
    }
    if (!shouldTriggerFault(rule)) {
      continue;
    }

    if (rule.times !== undefined && rule.times !== null) {
      if (rule.times <= 1) {
        state.faults.splice(idx, 1);
        if (rule.faultId) {
          state.prngs.delete(rule.faultId);
        }
      } else {
        state.faults[idx] = { ...rule, times: rule.times - 1 };
      }
    }
    return rule;
  }
  return null;
}

function validateIdempotencyKey(idempotencyKey: string): void {
  if (
    typeof idempotencyKey !== "string" ||
    !idempotencyKey.trim() ||
    idempotencyKey.length < 8 ||
    idempotencyKey.length > 128
  ) {
    throw new DemoApiError(
      400,
      "MISSING_IDEMPOTENCY_KEY",
      "Missing or invalid Idempotency-Key header: length must be between 8 and 128 characters.",
    );
  }
}

function validateAccountRef(
  label: "from" | "to",
  ref: CreateTransferRequest["from"] | undefined,
): void {
  if (
    !ref ||
    typeof ref.institutionId !== "string" ||
    !ref.institutionId.trim() ||
    typeof ref.accountReference !== "string" ||
    !ref.accountReference.trim()
  ) {
    throw new DemoApiError(
      400,
      "INVALID_REQUEST",
      `'${label}' institutionId and accountReference are required and must not be blank.`,
    );
  }
  if (ref.institutionId.length > MAX_IDENTIFIER_LENGTH) {
    throw new DemoApiError(
      400,
      "INVALID_REQUEST",
      `'${label}' institutionId must not exceed ${MAX_IDENTIFIER_LENGTH} characters.`,
    );
  }
  if (ref.accountReference.length > MAX_IDENTIFIER_LENGTH) {
    throw new DemoApiError(
      400,
      "INVALID_REQUEST",
      `'${label}' accountReference must not exceed ${MAX_IDENTIFIER_LENGTH} characters.`,
    );
  }
}

function validateTransferRequest(networkId: string, req: CreateTransferRequest): bigint {
  if (typeof networkId !== "string" || !networkId.trim()) {
    throw new DemoApiError(400, "INVALID_REQUEST", "networkId must not be blank.");
  }
  if (!req || typeof req !== "object") {
    throw new DemoApiError(400, "INVALID_REQUEST", "Transfer request body is required.");
  }
  validateAccountRef("from", req.from);
  validateAccountRef("to", req.to);

  if (
    req.from.institutionId === req.to.institutionId &&
    req.from.accountReference === req.to.accountReference
  ) {
    throw new DemoApiError(
      400,
      "INVALID_REQUEST",
      "Source and destination accounts must not be identical.",
    );
  }

  if (
    !req.money ||
    typeof req.money.amount !== "string" ||
    !req.money.amount.trim() ||
    typeof req.money.currency !== "string" ||
    !req.money.currency.trim()
  ) {
    throw new DemoApiError(400, "INVALID_REQUEST", "'money' amount and currency are required.");
  }
  if (!CURRENCY_PATTERN.test(req.money.currency)) {
    throw new DemoApiError(
      400,
      "INVALID_REQUEST",
      `currency must be three uppercase letters: ${req.money.currency}`,
    );
  }

  const amountScaled = parsePositiveScaledAmount(req.money.amount);

  if (typeof req.reference !== "string" || !req.reference.trim()) {
    throw new DemoApiError(
      400,
      "INVALID_REQUEST",
      "'reference' is required and must not be blank.",
    );
  }
  if (req.reference.length > MAX_REFERENCE_LENGTH) {
    throw new DemoApiError(
      400,
      "INVALID_REQUEST",
      `reference must not exceed ${MAX_REFERENCE_LENGTH} characters.`,
    );
  }

  return amountScaled;
}

function buildTransferFingerprint(
  networkId: string,
  req: CreateTransferRequest,
  amountScaled: bigint,
): string {
  return JSON.stringify({
    networkId,
    from: {
      institutionId: req.from.institutionId,
      accountReference: req.from.accountReference,
    },
    to: {
      institutionId: req.to.institutionId,
      accountReference: req.to.accountReference,
    },
    amountScaled: amountScaled.toString(),
    currency: req.money.currency.toUpperCase(),
    reference: req.reference,
  });
}

function requireRoutableParticipant(
  network: Network,
  institutionId: string,
  capability: Capability,
): Institution {
  if (!network.memberIds.includes(institutionId)) {
    throw new DemoApiError(
      422,
      "NOT_A_MEMBER",
      `Institution '${institutionId}' is not a member of network '${network.id}'.`,
    );
  }
  const inst = state.institutions.find((i) => i.id === institutionId);
  if (!inst) {
    throw new DemoApiError(
      422,
      "NOT_A_MEMBER",
      `Institution '${institutionId}' is not a member of network '${network.id}'.`,
    );
  }
  if (inst.status !== "ACTIVE") {
    throw new DemoApiError(
      422,
      "INSTITUTION_SUSPENDED",
      `Institution '${institutionId}' is suspended and cannot process transactions.`,
    );
  }
  if (!inst.capabilities.includes(capability)) {
    throw new DemoApiError(
      422,
      "CAPABILITY_NOT_SUPPORTED",
      `Institution '${institutionId}' has not declared capability ${capability}.`,
    );
  }
  return inst;
}

function validateTransferRouting(networkId: string, req: CreateTransferRequest): void {
  const network = state.networks.find((n) => n.id === networkId);
  if (!network) {
    throw new DemoApiError(404, "NETWORK_NOT_FOUND", `No network with id '${networkId}'.`);
  }
  requireRoutableParticipant(network, req.from.institutionId, "ACCOUNT_DEBIT");
  requireRoutableParticipant(network, req.to.institutionId, "ACCOUNT_CREDIT");
  if (!network.currencies.includes(req.money.currency)) {
    throw new DemoApiError(
      422,
      "ROUTING_ERROR",
      `Currency '${req.money.currency}' is not supported on network '${networkId}'.`,
    );
  }
}

type LegCheckResult =
  | { ok: true; account: DemoAccount }
  | { ok: false; reasonCode: "AC01" | "AC04" | "AM03" | "AM04"; message: string };

function evaluateAccountLeg(
  institutionId: string,
  accountReference: string,
  currency: string,
  direction: "DEBIT" | "CREDIT",
  amountScaled: bigint,
): LegCheckResult {
  const account = state.accounts.get(accountKey(institutionId, accountReference));
  if (!account) {
    return { ok: false, reasonCode: "AC01", message: "Account does not exist." };
  }
  if (account.closed) {
    return { ok: false, reasonCode: "AC04", message: "Account is closed." };
  }
  if (account.currency !== currency) {
    return {
      ok: false,
      reasonCode: "AM03",
      message: `Currency '${currency}' is not supported by account '${institutionId}:${accountReference}' (${account.currency}).`,
    };
  }
  if (direction === "DEBIT" && account.balanceScaled < amountScaled) {
    return { ok: false, reasonCode: "AM04", message: "Insufficient funds." };
  }
  return { ok: true, account };
}

type DemoLegQueryOutcome =
  | { kind: "COMPLETED" }
  | { kind: "NOT_FOUND" }
  | { kind: "ACCEPTED" }
  | { kind: "UNAVAILABLE" }
  | { kind: "REJECTED"; reasonCode: string };

function queryDemoLegStatus(
  events: TraceEventDto[],
  step: (ms: number) => { at: string; virtualAt: string },
  institutionId: string,
  queryTxId: string,
  leg: "DEBIT" | "CREDIT",
  appliedLookup: { txId: string; leg: "DEBIT" | "CREDIT" | "REVERSAL" },
  labels: {
    completedMsg: string;
    notFoundMsg: string;
  },
): DemoLegQueryOutcome {
  const path = `/finsim/v1/payments/${queryTxId}?leg=${leg}`;
  const override = consumeStatusQueryOverride(institutionId, queryTxId, leg);
  if (override?.kind === "UNAVAILABLE") {
    events.push({
      ...step(110),
      kind: "OUTBOUND_CALL",
      stage: "RESOLUTION",
      target: institutionId,
      request: { method: "GET", path },
      response: {
        error: "SOCKET_TIMEOUT",
        message: override.message ?? "Participant status query unavailable; remains UNKNOWN",
      },
      durationMs: 110,
    });
    return { kind: "UNAVAILABLE" };
  }
  if (override?.kind === "ACCEPTED") {
    events.push({
      ...step(24),
      kind: "OUTBOUND_CALL",
      stage: "RESOLUTION",
      target: institutionId,
      request: { method: "GET", path },
      response: {
        status: 200,
        transactionId: queryTxId,
        leg,
        paymentStatus: "ACCEPTED",
        provenance: "SYNTHETIC",
        message: "Participant is still processing leg; remains UNKNOWN",
      },
      durationMs: 24,
    });
    return { kind: "ACCEPTED" };
  }
  if (override?.kind === "REJECTED") {
    events.push({
      ...step(24),
      kind: "OUTBOUND_CALL",
      stage: "RESOLUTION",
      target: institutionId,
      request: { method: "GET", path },
      response: {
        status: 200,
        transactionId: queryTxId,
        leg,
        paymentStatus: "REJECTED",
        reasonCode: override.reasonCode,
        provenance: "SYNTHETIC",
        message: override.message ?? `Participant reported REJECTED (${override.reasonCode})`,
      },
      durationMs: 24,
    });
    return { kind: "REJECTED", reasonCode: override.reasonCode };
  }

  if (appliedLookup.leg === "REVERSAL") {
    const rejected = state.rejectedReversals.get(appliedLookup.txId);
    if (rejected) {
      events.push({
        ...step(24),
        kind: "OUTBOUND_CALL",
        stage: "RESOLUTION",
        target: institutionId,
        request: { method: "GET", path },
        response: {
          status: 200,
          transactionId: queryTxId,
          leg,
          paymentStatus: "REJECTED",
          reasonCode: rejected.reasonCode,
          provenance: "SYNTHETIC",
          message: rejected.message,
        },
        durationMs: 24,
      });
      return { kind: "REJECTED", reasonCode: rejected.reasonCode };
    }
  } else {
    const rejected = state.rejectedLegs.get(`${appliedLookup.txId}:${appliedLookup.leg}`);
    if (rejected) {
      events.push({
        ...step(24),
        kind: "OUTBOUND_CALL",
        stage: "RESOLUTION",
        target: institutionId,
        request: { method: "GET", path },
        response: {
          status: 200,
          transactionId: queryTxId,
          leg,
          paymentStatus: "REJECTED",
          reasonCode: rejected.reasonCode,
          provenance: "SYNTHETIC",
          message: rejected.message,
        },
        durationMs: 24,
      });
      return { kind: "REJECTED", reasonCode: rejected.reasonCode };
    }
  }

  const applied = state.appliedLegs.get(appliedLookup.txId)?.has(appliedLookup.leg) ?? false;
  if (applied) {
    events.push({
      ...step(24),
      kind: "OUTBOUND_CALL",
      stage: "RESOLUTION",
      target: institutionId,
      request: { method: "GET", path },
      response: {
        status: 200,
        transactionId: queryTxId,
        leg,
        paymentStatus: "COMPLETED",
        provenance: "SYNTHETIC",
        message: labels.completedMsg,
      },
      durationMs: 24,
    });
    return { kind: "COMPLETED" };
  }

  events.push({
    ...step(24),
    kind: "OUTBOUND_CALL",
    stage: "RESOLUTION",
    target: institutionId,
    request: { method: "GET", path },
    response: {
      status: 404,
      code: "LEG_NOT_FOUND",
      message: labels.notFoundMsg,
    },
    durationMs: 24,
  });
  return { kind: "NOT_FOUND" };
}

function applyReversalCreditOnce(txId: string, institutionId: string, accountReference: string, amountScaled: bigint): void {
  const legs = state.appliedLegs.get(txId);
  const fromAcct = state.accounts.get(accountKey(institutionId, accountReference));
  if (fromAcct && legs?.has("DEBIT") && !legs.has("REVERSAL")) {
    fromAcct.balanceScaled += amountScaled;
    markLegApplied(txId, "REVERSAL");
  }
}

function reverseAppliedDebitAndReject(
  txId: string,
  transfer: TransferResponse,
  amountScaled: bigint,
  reasonCode: string,
  emitter: "FINSIM" | "DESTINATION",
  details: string,
  events: TraceEventDto[],
  stages: TransferResponse["stageHistory"],
  step: (ms: number) => { at: string; virtualAt: string },
  reversalStage: DemoExecutionStage,
): TransferResponse {
  const revId = `${txId}-rev`;
  const revRequest = {
    transactionId: revId,
    idempotencyKey: revId,
    leg: "CREDIT",
    reversalOf: txId,
    accountReference: transfer.from.accountReference,
    money: transfer.money,
    provenance: "SYNTHETIC",
  };
  const reversalFault = consumeMatchingFault(transfer.from.institutionId, reversalStage);
  const revCheck = evaluateAccountLeg(
    transfer.from.institutionId,
    transfer.from.accountReference,
    transfer.money.currency,
    "CREDIT",
    amountScaled,
  );
  const postOverride = consumePaymentPostOverride(transfer.from.institutionId, revId, "CREDIT");

  if (reversalFault) {
    events.push({
      ...step(5),
      kind: "FAULT_INJECTED",
      stage: reversalStage === "REVERSAL" ? "REVERSAL" : "RESOLUTION",
      target: transfer.from.institutionId,
      faultId: reversalFault.faultId,
    });
  }

  if (reversalFault?.type === "TIMEOUT") {
    const lostAckAfterProcessing =
      reversalFault.behavior === "RESPONSE_LOST_AFTER_PROCESSING" &&
      revCheck.ok &&
      postOverride === null;
    if (lostAckAfterProcessing) {
      applyReversalCreditOnce(
        txId,
        transfer.from.institutionId,
        transfer.from.accountReference,
        amountScaled,
      );
    }
    events.push({
      ...step(110),
      kind: "OUTBOUND_CALL",
      stage: "RESOLUTION",
      target: transfer.from.institutionId,
      request: revRequest,
      response: {
        error: "SOCKET_TIMEOUT",
        behavior: reversalFault.behavior ?? "BEFORE_PROCESSING",
        message: lostAckAfterProcessing
          ? "Injected TIMEOUT (RESPONSE_LOST_AFTER_PROCESSING): reversal applied at source, response lost; remains UNKNOWN (REVERSE_DEBIT)"
          : "Compensating reversal timed out; remains UNKNOWN (REVERSE_DEBIT)",
      },
      durationMs: 110,
    });
    if (transfer.state !== "UNKNOWN") {
      events.push({
        ...step(2),
        kind: "STATE_CHANGE",
        stage: reversalStage,
        fromState: transfer.state,
        toState: "UNKNOWN",
      });
    }
    state.pendingRejectionReasons.set(txId, reasonCode);
    const updated: TransferResponse = {
      ...transfer,
      updatedAt: new Date().toISOString(),
      state: "UNKNOWN",
      currentStage: "REVERSAL",
      reasonCode: null,
      emittedBy: null,
      pendingAction: "REVERSE_DEBIT",
      needsManualReview: false,
      stageHistory: [
        ...stages,
        {
          stage: "CREDIT_LEG",
          outcome: "UNKNOWN",
          at: step(0).at,
          details: `${details}; compensating debit reversal timed out`,
        },
      ],
    };
    updated.updatedAt = new Date().toISOString();
    state.transfers.set(txId, updated);
    state.traces.set(txId, events);
    return updated;
  }

  if (postOverride?.kind === "ACCEPTED") {
    events.push({
      ...step(26),
      kind: "OUTBOUND_CALL",
      stage: "REVERSAL",
      target: transfer.from.institutionId,
      request: revRequest,
      response: { status: "ACCEPTED", leg: "CREDIT", reversalOf: txId, provenance: "SYNTHETIC" },
      durationMs: 26,
    });
    if (transfer.state !== "UNKNOWN") {
      events.push({
        ...step(2),
        kind: "STATE_CHANGE",
        stage: reversalStage,
        fromState: transfer.state,
        toState: "UNKNOWN",
      });
    }
    state.pendingRejectionReasons.set(txId, reasonCode);
    const updated: TransferResponse = {
      ...transfer,
      state: "UNKNOWN",
      currentStage: "REVERSAL",
      reasonCode: null,
      emittedBy: null,
      pendingAction: "REVERSE_DEBIT",
      needsManualReview: false,
      stageHistory: [
        ...stages,
        {
          stage: "REVERSAL",
          outcome: "UNKNOWN",
          at: step(0).at,
          details: `${details}; compensating reversal accepted and still processing`,
        },
      ],
    };
    updated.updatedAt = new Date().toISOString();
    state.transfers.set(txId, updated);
    state.traces.set(txId, events);
    return updated;
  }

  if (postOverride?.kind === "REJECTED" || !revCheck.ok) {
    const rejectedCheck = revCheck.ok ? null : revCheck;
    const revErrCode =
      postOverride?.kind === "REJECTED"
        ? postOverride.reasonCode
        : (rejectedCheck?.reasonCode ?? "MS03");
    const revErrMsg =
      postOverride?.kind === "REJECTED"
        ? (postOverride.message ?? `Reversal rejected by source (${revErrCode})`)
        : (rejectedCheck?.message ?? `Reversal rejected by source (${revErrCode})`);
    events.push({
      ...step(26),
      kind: "OUTBOUND_CALL",
      stage: "REVERSAL",
      target: transfer.from.institutionId,
      request: revRequest,
      response: {
        status: "REJECTED",
        leg: "CREDIT",
        reversalOf: txId,
        reasonCode: revErrCode,
        message: revErrMsg,
        idempotentReplay: false,
      },
      durationMs: 26,
    });
    if (reversalFault?.type === "DUPLICATE_DELIVERY") {
      events.push({
        ...step(16),
        kind: "OUTBOUND_CALL",
        stage: "REVERSAL",
        target: transfer.from.institutionId,
        request: revRequest,
        response: {
          status: "REJECTED",
          leg: "CREDIT",
          reversalOf: txId,
          reasonCode: revErrCode,
          message: revErrMsg,
          idempotentReplay: true,
        },
        durationMs: 16,
      });
    }
    if (transfer.state !== "UNKNOWN") {
      events.push({
        ...step(2),
        kind: "STATE_CHANGE",
        stage: reversalStage,
        fromState: transfer.state,
        toState: "UNKNOWN",
      });
    }
    state.rejectedReversals.set(txId, { reasonCode: revErrCode, message: revErrMsg });
    state.pendingRejectionReasons.set(txId, reasonCode);
    const updated: TransferResponse = {
      ...transfer,
      state: "UNKNOWN",
      currentStage: "REVERSAL",
      reasonCode: null,
      emittedBy: null,
      pendingAction: "REVERSE_DEBIT",
      needsManualReview: true,
      stageHistory: [
        ...stages,
        {
          stage: "REVERSAL",
          outcome: "FAILED",
          at: step(0).at,
          details: `Reversal rejected by source (${revErrCode}); manual review required`,
        },
      ],
    };
    updated.updatedAt = new Date().toISOString();
    state.transfers.set(txId, updated);
    state.traces.set(txId, events);
    return updated;
  }

  const revDelay = reversalFault?.type === "DELAY" ? reversalFault.delayMs ?? 350 : 26;
  applyReversalCreditOnce(
    txId,
    transfer.from.institutionId,
    transfer.from.accountReference,
    amountScaled,
  );

  events.push({
    ...step(revDelay),
    kind: "OUTBOUND_CALL",
    stage: "REVERSAL",
    target: transfer.from.institutionId,
    request: revRequest,
    response: {
      status: "COMPLETED",
      leg: "CREDIT",
      reversalOf: txId,
      provenance: "SYNTHETIC",
      idempotentReplay: false,
    },
    durationMs: revDelay,
  });
  if (reversalFault?.type === "DUPLICATE_DELIVERY") {
    events.push({
      ...step(16),
      kind: "OUTBOUND_CALL",
      stage: "REVERSAL",
      target: transfer.from.institutionId,
      request: revRequest,
      response: {
        status: "COMPLETED",
        leg: "CREDIT",
        reversalOf: txId,
        provenance: "SYNTHETIC",
        idempotentReplay: true,
      },
      durationMs: 16,
    });
  }
  events.push({
    ...step(3),
    kind: "STATE_CHANGE",
    stage: "REVERSAL",
    fromState: transfer.state,
    toState: "REJECTED",
  });

  state.pendingRejectionReasons.delete(txId);
  const updated: TransferResponse = {
    ...transfer,
      updatedAt: new Date().toISOString(),
    state: "REJECTED",
    currentStage: "REVERSAL",
    reasonCode,
    emittedBy: emitter,
    pendingAction: "NONE",
    needsManualReview: false,
    stageHistory: [
      ...stages,
      {
        stage: "REVERSAL",
        outcome: "REJECTED",
        at: step(0).at,
        details,
      },
    ],
  };
  updated.updatedAt = new Date().toISOString();
  state.transfers.set(txId, updated);
  state.traces.set(txId, events);
  return updated;
}

function finalizeTransferRejected(
  transactionId: string,
  tx: TransferResponse,
  reasonCode: string,
  emitter: "FINSIM" | "SOURCE" | "DESTINATION",
  details: string,
  events: TraceEventDto[],
  step: (ms: number) => { at: string; virtualAt: string },
  stage: string = "RESOLUTION",
): TransferResponse {
  const transition = step(3);
  events.push({
    ...transition,
    kind: "STATE_CHANGE",
    stage,
    fromState: "UNKNOWN",
    toState: "REJECTED",
  });
  state.pendingRejectionReasons.delete(transactionId);
  const updated: TransferResponse = {
    ...tx,
    state: "REJECTED",
    currentStage: stage,
    reasonCode,
    emittedBy: emitter,
    pendingAction: "NONE",
    needsManualReview: false,
    stageHistory: [
      ...tx.stageHistory,
      {
        stage,
        outcome: "REJECTED",
        at: transition.at,
        details,
      },
    ],
  };
  updated.updatedAt = new Date().toISOString();
  state.transfers.set(transactionId, updated);
  return updated;
}

function finalizeTransferCompleted(
  transactionId: string,
  tx: TransferResponse,
  details: string,
  events: TraceEventDto[],
  step: (ms: number) => { at: string; virtualAt: string },
): TransferResponse {
  const transition = step(3);
  events.push({
    ...transition,
    kind: "STATE_CHANGE",
    stage: "RESOLUTION",
    fromState: "UNKNOWN",
    toState: "COMPLETED",
  });
  const updated: TransferResponse = {
    ...tx,
    state: "COMPLETED",
    currentStage: "RESOLUTION",
    reasonCode: null,
    emittedBy: null,
    pendingAction: "NONE",
    needsManualReview: false,
    stageHistory: [
      ...tx.stageHistory,
      {
        stage: "RESOLUTION",
        outcome: "COMPLETED",
        at: transition.at,
        details,
      },
    ],
  };
  updated.updatedAt = new Date().toISOString();
  state.transfers.set(transactionId, updated);
  return updated;
}

function resolvePendingReversal(
  transactionId: string,
  tx: TransferResponse,
  amountScaled: bigint,
  events: TraceEventDto[],
  step: (ms: number) => { at: string; virtualAt: string },
): TransferResponse {
  const pendingReason = state.pendingRejectionReasons.get(transactionId) ?? "MS03";
  const revId = `${transactionId}-rev`;
  const revStatus = queryDemoLegStatus(
    events,
    step,
    tx.from.institutionId,
    revId,
    "CREDIT",
    { txId: transactionId, leg: "REVERSAL" },
    {
      completedMsg: "Source confirmed reversal already applied; completing rejection without duplicate refund",
      notFoundMsg: "Reversal leg not found at source; re-sending reversal with original key",
    },
  );

  if (revStatus.kind === "UNAVAILABLE" || revStatus.kind === "ACCEPTED") {
    return tx;
  }
  if (revStatus.kind === "REJECTED") {
    const updated: TransferResponse = {
      ...tx,
      state: "UNKNOWN",
      currentStage: "REVERSAL",
      pendingAction: "REVERSE_DEBIT",
      needsManualReview: true,
      stageHistory: [
        ...tx.stageHistory,
        {
          stage: "REVERSAL",
          outcome: "FAILED",
          at: step(0).at,
          details: `Source rejected reversal (${revStatus.reasonCode}); manual review required`,
        },
      ],
    };
    updated.updatedAt = new Date().toISOString();
    state.transfers.set(transactionId, updated);
    return updated;
  }
  if (revStatus.kind === "COMPLETED") {
    return finalizeTransferRejected(
      transactionId,
      tx,
      pendingReason,
      "DESTINATION",
      `Source confirmed pending debit reversal (${pendingReason}) already completed without duplicate refund`,
      events,
      step,
      "REVERSAL",
    );
  }

  return reverseAppliedDebitAndReject(
    transactionId,
    tx,
    amountScaled,
    pendingReason,
    "DESTINATION",
    `Completed pending debit reversal after destination rejection (${pendingReason})`,
    events,
    tx.stageHistory,
    step,
    "RESOLVE_REVERSAL",
  );
}

export const demoEngine = {
  listInstitutions(): Institution[] {
    return [...state.institutions];
  },

  registerInstitution(req: RegisterInstitutionRequest): Institution {
    if (
      !req ||
      typeof req.id !== "string" ||
      !SLUG_PATTERN.test(req.id) ||
      typeof req.name !== "string" ||
      !req.name.trim() ||
      req.name.length > 100 ||
      typeof req.baseUrl !== "string" ||
      !req.baseUrl.trim()
    ) {
      throw new DemoApiError(
        400,
        "INVALID_INSTITUTION",
        "id (2-63 lowercase/digit/hyphen), name (1-100 chars), and baseUrl are required.",
      );
    }
    if (!SUPPORTED_INSTITUTION_TYPES.has(req.type)) {
      throw new DemoApiError(
        400,
        "INVALID_INSTITUTION",
        `Unsupported institution type '${String(req.type)}'.`,
      );
    }
    if (
      !Array.isArray(req.capabilities) ||
      req.capabilities.length === 0 ||
      req.capabilities.some((cap) => !SUPPORTED_CAPABILITIES.has(cap))
    ) {
      throw new DemoApiError(
        400,
        "INVALID_INSTITUTION",
        "At least one valid capability must be declared.",
      );
    }

    const trimmedName = req.name.trim();
    const normalizedUrl = normalizeBaseUrl(req.baseUrl);
    const normalizedCaps = normalizeCapabilities(req.capabilities);

    const existing = state.institutions.find((i) => i.id === req.id);
    if (existing) {
      const existingCaps = normalizeCapabilities(existing.capabilities);
      const sameCaps =
        existingCaps.length === normalizedCaps.length &&
        existingCaps.every((cap, i) => cap === normalizedCaps[i]);
      if (
        normalizeBaseUrl(existing.baseUrl) === normalizedUrl &&
        existing.name.trim() === trimmedName &&
        existing.type === req.type &&
        sameCaps
      ) {
        return existing;
      }
      throw new DemoApiError(
        409,
        "INSTITUTION_ALREADY_EXISTS",
        `An institution with id '${req.id}' already exists with a different definition.`,
      );
    }

    const created: Institution = {
      id: req.id,
      name: trimmedName,
      type: req.type,
      baseUrl: normalizedUrl,
      capabilities: normalizedCaps,
      status: "ACTIVE",
      provenance: "SYNTHETIC",
    };
    state.institutions.push(created);
    return created;
  },

  listNetworks(): Network[] {
    return [...state.networks];
  },

  getNetworkDirectory(networkId: string): NetworkDirectory {
    const net = state.networks.find((n) => n.id === networkId);
    if (!net) {
      throw new DemoApiError(404, "NETWORK_NOT_FOUND", `No network with id '${networkId}'.`);
    }
    const participants = state.institutions.filter(
      (i) => net.memberIds.includes(i.id) && i.status === "ACTIVE",
    );
    return {
      networkId: net.id,
      name: net.name,
      currencies: net.currencies,
      participants,
    };
  },

  addNetworkMember(networkId: string, institutionId: string): Network {
    const net = state.networks.find((n) => n.id === networkId);
    if (!net) {
      throw new DemoApiError(404, "NETWORK_NOT_FOUND", `No network with id '${networkId}'.`);
    }
    if (typeof institutionId !== "string" || !institutionId.trim()) {
      throw new DemoApiError(400, "INVALID_INSTITUTION", "institutionId must not be blank.");
    }
    const trimmedInstId = institutionId.trim();
    const inst = state.institutions.find((i) => i.id === trimmedInstId);
    if (!inst) {
      throw new DemoApiError(
        404,
        "INSTITUTION_NOT_FOUND",
        `No institution with id '${trimmedInstId}'.`,
      );
    }
    if (!net.memberIds.includes(trimmedInstId)) {
      net.memberIds = [...net.memberIds, trimmedInstId];
    }
    return { ...net };
  },

  listFaults(): FaultRuleDto[] {
    return [...state.faults];
  },

  getClock(): VirtualClockState {
    return {
      virtualNow: new Date(DEMO_VIRTUAL_EPOCH_MS + state.virtualOffsetMs).toISOString(),
      baseline: new Date(DEMO_VIRTUAL_EPOCH_MS).toISOString(),
      pendingEvents: 0,
      controlEnabled: true,
    };
  },

  advanceClock(req: AdvanceClockRequest): AdvanceClockResponse {
    const hasAdvanceBy = Boolean(req?.advanceBy?.trim());
    const hasAdvanceTo = Boolean(req?.advanceTo?.trim());
    if (hasAdvanceBy === hasAdvanceTo) {
      throw new DemoApiError(
        400,
        "INVALID_REQUEST",
        "Specify exactly one of 'advanceBy' or 'advanceTo' (mutually exclusive).",
      );
    }

    const previousMs = DEMO_VIRTUAL_EPOCH_MS + state.virtualOffsetMs;
    const previousVirtualTime = new Date(previousMs).toISOString();

    if (hasAdvanceBy) {
      const deltaMs = parsePositiveIsoDurationMs(req.advanceBy!);
      if (deltaMs === null) {
        throw new DemoApiError(
          400,
          "INVALID_REQUEST",
          `Invalid or non-positive advanceBy duration '${req.advanceBy}'.`,
        );
      }
      state.virtualOffsetMs += deltaMs;
      return {
        previousVirtualTime,
        virtualNow: new Date(previousMs + deltaMs).toISOString(),
        drainedEvents: 0,
      };
    }

    const targetMs = Date.parse(req.advanceTo!.trim());
    if (Number.isNaN(targetMs)) {
      throw new DemoApiError(
        400,
        "INVALID_REQUEST",
        `Invalid advanceTo ISO-8601 timestamp '${req.advanceTo}'.`,
      );
    }
    if (targetMs < previousMs) {
      throw new DemoApiError(
        400,
        "INVALID_REQUEST",
        `advanceTo target '${req.advanceTo}' must not precede current virtualNow '${previousVirtualTime}'.`,
      );
    }
    state.virtualOffsetMs = targetMs - DEMO_VIRTUAL_EPOCH_MS;
    return {
      previousVirtualTime,
      virtualNow: new Date(targetMs).toISOString(),
      drainedEvents: 0,
    };
  },

  addFault(rule: FaultRuleDto): FaultRuleDto {
    if (!rule || typeof rule.target !== "string" || !rule.target.trim()) {
      throw new DemoApiError(400, "INVALID_REQUEST", "Target institution is required.");
    }
    const trimmedTarget = rule.target.trim();
    if (trimmedTarget.length > MAX_IDENTIFIER_LENGTH) {
      throw new DemoApiError(
        400,
        "INVALID_REQUEST",
        `Target institution must be at most ${MAX_IDENTIFIER_LENGTH} characters.`,
      );
    }
    if (rule.type === "DELAY") {
      if (
        rule.delayMs !== undefined &&
        rule.delayMs !== null &&
        (!Number.isFinite(rule.delayMs) || rule.delayMs < 0)
      ) {
        throw new DemoApiError(
          400,
          "INVALID_REQUEST",
          "delayMs must be non-negative for DELAY fault type.",
        );
      }
    }
    if (
      rule.probability !== undefined &&
      rule.probability !== null &&
      (!Number.isFinite(rule.probability) || rule.probability < 0.0 || rule.probability > 1.0)
    ) {
      throw new DemoApiError(
        400,
        "INVALID_REQUEST",
        "probability must be between 0.0 and 1.0 inclusive.",
      );
    }
    if (
      rule.times !== undefined &&
      rule.times !== null &&
      (!Number.isInteger(rule.times) || rule.times <= 0)
    ) {
      throw new DemoApiError(
        400,
        "INVALID_REQUEST",
        "times must be greater than 0 if specified.",
      );
    }
    if (
      rule.seed !== undefined &&
      rule.seed !== null &&
      !Number.isSafeInteger(rule.seed)
    ) {
      throw new DemoApiError(400, "INVALID_REQUEST", "seed must be an integer if specified.");
    }
    const normalizedStage = rule.stage?.trim()
      ? (rule.stage.trim().toUpperCase() as FaultStage)
      : undefined;
    if (normalizedStage && !SUPPORTED_FAULT_STAGES.has(normalizedStage)) {
      throw new DemoApiError(
        400,
        "INVALID_REQUEST",
        `Unsupported fault stage '${rule.stage}'. Supported stages: DEBIT, DEBIT_SOURCE, CREDIT, CREDIT_DESTINATION, RESOLVE_CREDIT, REVERSAL, RESOLVE_REVERSAL.`,
      );
    }
    const behavior: FaultBehavior = rule.behavior ?? "BEFORE_PROCESSING";
    if (behavior === "RESPONSE_LOST_AFTER_PROCESSING" && rule.type !== "TIMEOUT") {
      throw new DemoApiError(
        400,
        "INVALID_REQUEST",
        "RESPONSE_LOST_AFTER_PROCESSING behavior is only supported for TIMEOUT faults.",
      );
    }
    const faultId = `flt-${String(state.faultSeq++).padStart(4, "0")}`;
    const created: FaultRuleDto = {
      ...rule,
      target: trimmedTarget,
      stage: normalizedStage ?? null,
      behavior,
      faultId,
      probability: rule.probability ?? 1.0,
    };
    state.faults.push(created);
    state.prngs.delete(faultId);
    return created;
  },

  deleteFault(faultId: string): void {
    const idx = state.faults.findIndex((f) => f.faultId === faultId);
    if (idx === -1) {
      throw new DemoApiError(404, "NOT_FOUND", `Fault '${faultId}' not found.`);
    }
    state.faults.splice(idx, 1);
    state.prngs.delete(faultId);
  },

  clearFaults(): void {
    state.faults = [];
    state.prngs.clear();
  },

  createTransferWithStatus(
    networkId: string,
    idempotencyKey: string,
    req: CreateTransferRequest,
  ): { transfer: TransferResponse; replayed: boolean; status: 200 | 201 } {
    const prev = state.idempotencyIndex.get(idempotencyKey);
    const transfer = this.createTransfer(networkId, idempotencyKey, req);
    const replayed = Boolean(prev && prev.transactionId === transfer.transactionId);
    return { transfer, replayed, status: replayed ? 200 : 201 };
  },

  createTransfer(
    networkId: string,
    idempotencyKey: string,
    req: CreateTransferRequest,
  ): TransferResponse {
    validateIdempotencyKey(idempotencyKey);
    const amountScaled = validateTransferRequest(networkId, req);

    const fingerprint = buildTransferFingerprint(networkId, req, amountScaled);
    const prev = state.idempotencyIndex.get(idempotencyKey);
    if (prev) {
      if (prev.fingerprint !== fingerprint) {
        throw new DemoApiError(
          409,
          "IDEMPOTENCY_CONFLICT",
          `Idempotency-Key '${idempotencyKey}' was already used with a different request body.`,
        );
      }
      const existing = state.transfers.get(prev.transactionId)!;
      if (existing.state === "UNKNOWN") {
        throw new DemoApiError(
          409,
          "RECONCILIATION_REQUIRED",
          `Transfer '${existing.transactionId}' is UNKNOWN and must be resolved before retry.`,
        );
      }
      return existing;
    }

    validateTransferRouting(networkId, req);

    const txId = `tx-${String(state.seq++).padStart(5, "0")}`;
    const events: TraceEventDto[] = [];
    const stages: TransferResponse["stageHistory"] = [];

    const step = simulatedTimeline(events);

    events.push({ ...step(0), kind: "STAGE", stage: "VALIDATION" });
    events.push({
      ...step(4),
      kind: "STATE_CHANGE",
      stage: "VALIDATION",
      fromState: "CREATED",
      toState: "ACCEPTED",
    });
    stages.push({
      stage: "VALIDATION",
      outcome: "PASSED",
      at: step(0).at,
      details: `Verified members on network '${networkId}'`,
    });

    events.push({
      ...step(3),
      kind: "STATE_CHANGE",
      stage: "DEBIT_LEG",
      fromState: "ACCEPTED",
      toState: "IN_PROGRESS",
    });
    events.push({ ...step(2), kind: "STAGE", stage: "DEBIT_LEG" });

    // Evaluate DEBIT fault on source
    const debitFault = consumeMatchingFault(req.from.institutionId, "DEBIT_SOURCE");
    const debitReqPayload = {
      transactionId: txId,
      leg: "DEBIT",
      accountReference: req.from.accountReference,
      money: req.money,
      reference: req.reference,
      provenance: "SYNTHETIC",
    };

    if (debitFault) {
      events.push({
        ...step(2),
        kind: "FAULT_INJECTED",
        stage: "DEBIT_LEG",
        target: req.from.institutionId,
        faultId: debitFault.faultId,
      });
    }

    const debitCheck = evaluateAccountLeg(
      req.from.institutionId,
      req.from.accountReference,
      req.money.currency,
      "DEBIT",
      amountScaled,
    );

    if (debitFault?.type === "TIMEOUT") {
      const processedAfterFault = debitFault.behavior === "RESPONSE_LOST_AFTER_PROCESSING";
      const lostAckAfterProcessing = processedAfterFault && debitCheck.ok;
      if (lostAckAfterProcessing) {
        debitCheck.account.balanceScaled -= amountScaled;
        markLegApplied(txId, "DEBIT");
      } else if (processedAfterFault && !debitCheck.ok) {
        recordRejectedLeg(txId, "DEBIT", debitCheck.reasonCode, debitCheck.message);
      }
      events.push({
        ...step(120),
        kind: "OUTBOUND_CALL",
        stage: "DEBIT_LEG",
        target: req.from.institutionId,
        request: debitReqPayload,
        response: {
          error: "SOCKET_TIMEOUT",
          behavior: debitFault.behavior ?? "BEFORE_PROCESSING",
          message: lostAckAfterProcessing
            ? "Injected TIMEOUT (RESPONSE_LOST_AFTER_PROCESSING): DEBIT applied at source, response lost"
            : processedAfterFault
              ? "Injected TIMEOUT (RESPONSE_LOST_AFTER_PROCESSING): DEBIT processed and rejected at source, response lost"
              : "Injected TIMEOUT fault on DEBIT leg",
        },
        durationMs: 120,
      });
      events.push({
        ...step(2),
        kind: "STATE_CHANGE",
        stage: "DEBIT_LEG",
        fromState: "IN_PROGRESS",
        toState: "UNKNOWN",
      });
      stages.push({
        stage: "DEBIT_LEG",
        outcome: "UNKNOWN",
        at: step(0).at,
        details: `Timeout calling ${req.from.institutionId}; reconciliation required`,
      });
      const transfer: TransferResponse = {
        networkId, createdAt: new Date().toISOString(), updatedAt: new Date().toISOString(),
        transactionId: txId,
        state: "UNKNOWN",
        currentStage: "DEBIT_LEG",
        reasonCode: null,
        emittedBy: null,
        pendingAction: "NONE",
        needsManualReview: false,
        from: req.from,
        to: req.to,
        money: req.money,
        reference: req.reference,
        stageHistory: stages,
        provenance: "SYNTHETIC",
      };
      state.transfers.set(txId, transfer);
      state.traces.set(txId, events);
      state.idempotencyIndex.set(idempotencyKey, { fingerprint, transactionId: txId });
      return transfer;
    }

    const debitDelay = debitFault?.type === "DELAY" ? debitFault.delayMs ?? 350 : 28;

    if (!debitCheck.ok) {
      events.push({
        ...step(debitDelay),
        kind: "OUTBOUND_CALL",
        stage: "DEBIT_LEG",
        target: req.from.institutionId,
        request: debitReqPayload,
        response: {
          status: "REJECTED",
          reasonCode: debitCheck.reasonCode,
          message: debitCheck.message,
          idempotentReplay: false,
        },
        durationMs: debitDelay,
      });
      if (debitFault?.type === "DUPLICATE_DELIVERY") {
        events.push({
          ...step(18),
          kind: "OUTBOUND_CALL",
          stage: "DEBIT_LEG",
          target: req.from.institutionId,
          request: debitReqPayload,
          response: {
            status: "REJECTED",
            reasonCode: debitCheck.reasonCode,
            message: debitCheck.message,
            idempotentReplay: true,
          },
          durationMs: 18,
        });
      }
      events.push({
        ...step(2),
        kind: "STATE_CHANGE",
        stage: "DEBIT_LEG",
        fromState: "IN_PROGRESS",
        toState: "REJECTED",
      });
      stages.push({
        stage: "DEBIT_LEG",
        outcome: "REJECTED",
        at: step(0).at,
        details: `Source rejected debit with ${debitCheck.reasonCode}: ${debitCheck.message}`,
      });
      const transfer: TransferResponse = {
        networkId, createdAt: new Date().toISOString(), updatedAt: new Date().toISOString(),
        transactionId: txId,
        state: "REJECTED",
        currentStage: "DEBIT_LEG",
        reasonCode: debitCheck.reasonCode,
        emittedBy: "SOURCE",
        pendingAction: "NONE",
        needsManualReview: false,
        from: req.from,
        to: req.to,
        money: req.money,
        reference: req.reference,
        stageHistory: stages,
        provenance: "SYNTHETIC",
      };
      state.transfers.set(txId, transfer);
      state.traces.set(txId, events);
      state.idempotencyIndex.set(idempotencyKey, { fingerprint, transactionId: txId });
      return transfer;
    }

    // Apply debit
    debitCheck.account.balanceScaled -= amountScaled;
    markLegApplied(txId, "DEBIT");
    events.push({
      ...step(debitDelay),
      kind: "OUTBOUND_CALL",
      stage: "DEBIT_LEG",
      target: req.from.institutionId,
      request: debitReqPayload,
      response: { status: "COMPLETED", leg: "DEBIT", idempotentReplay: false },
      durationMs: debitDelay,
    });
    if (debitFault?.type === "DUPLICATE_DELIVERY") {
      events.push({
        ...step(18),
        kind: "OUTBOUND_CALL",
        stage: "DEBIT_LEG",
        target: req.from.institutionId,
        request: debitReqPayload,
        response: { status: "COMPLETED", leg: "DEBIT", idempotentReplay: true },
        durationMs: 18,
      });
    }
    stages.push({
      stage: "DEBIT_LEG",
      outcome: "COMPLETED",
      at: step(0).at,
      details: `Debited ${req.money.amount} ${req.money.currency} at ${req.from.institutionId}`,
    });

    // CREDIT leg
    events.push({ ...step(3), kind: "STAGE", stage: "CREDIT_LEG" });
    const creditFault = consumeMatchingFault(req.to.institutionId, "CREDIT_DESTINATION");
    const creditReqPayload = {
      transactionId: txId,
      leg: "CREDIT",
      accountReference: req.to.accountReference,
      money: req.money,
      reference: req.reference,
      provenance: "SYNTHETIC",
    };

    if (creditFault) {
      events.push({
        ...step(2),
        kind: "FAULT_INJECTED",
        stage: "CREDIT_LEG",
        target: req.to.institutionId,
        faultId: creditFault.faultId,
      });
    }

    const creditCheck = evaluateAccountLeg(
      req.to.institutionId,
      req.to.accountReference,
      req.money.currency,
      "CREDIT",
      amountScaled,
    );

    if (creditFault?.type === "TIMEOUT") {
      const processedAfterFault = creditFault.behavior === "RESPONSE_LOST_AFTER_PROCESSING";
      const lostAckAfterProcessing = processedAfterFault && creditCheck.ok;
      if (lostAckAfterProcessing) {
        creditCheck.account.balanceScaled += amountScaled;
        markLegApplied(txId, "CREDIT");
      } else if (processedAfterFault && !creditCheck.ok) {
        recordRejectedLeg(txId, "CREDIT", creditCheck.reasonCode, creditCheck.message);
      }
      events.push({
        ...step(140),
        kind: "OUTBOUND_CALL",
        stage: "CREDIT_LEG",
        target: req.to.institutionId,
        request: creditReqPayload,
        response: {
          error: "SOCKET_TIMEOUT",
          behavior: creditFault.behavior ?? "BEFORE_PROCESSING",
          message: lostAckAfterProcessing
            ? "Injected TIMEOUT (RESPONSE_LOST_AFTER_PROCESSING): CREDIT applied at destination, response lost"
            : processedAfterFault
              ? "Injected TIMEOUT (RESPONSE_LOST_AFTER_PROCESSING): CREDIT processed and rejected at destination, response lost"
              : "Injected TIMEOUT fault on CREDIT leg",
        },
        durationMs: 140,
      });
      events.push({
        ...step(2),
        kind: "STATE_CHANGE",
        stage: "CREDIT_LEG",
        fromState: "IN_PROGRESS",
        toState: "UNKNOWN",
      });
      stages.push({
        stage: "CREDIT_LEG",
        outcome: "UNKNOWN",
        at: step(0).at,
        details: lostAckAfterProcessing
          ? `Response lost after ${req.to.institutionId} applied credit; reconciliation will confirm without double-crediting`
          : `Timeout calling ${req.to.institutionId}; debit applied, credit outcome unknown (ADR 0001)`,
      });
      const transfer: TransferResponse = {
        networkId, createdAt: new Date().toISOString(), updatedAt: new Date().toISOString(),
        transactionId: txId,
        state: "UNKNOWN",
        currentStage: "CREDIT_LEG",
        reasonCode: null,
        emittedBy: null,
        pendingAction: "RETRY_CREDIT",
        needsManualReview: false,
        from: req.from,
        to: req.to,
        money: req.money,
        reference: req.reference,
        stageHistory: stages,
        provenance: "SYNTHETIC",
      };
      state.transfers.set(txId, transfer);
      state.traces.set(txId, events);
      state.idempotencyIndex.set(idempotencyKey, { fingerprint, transactionId: txId });
      return transfer;
    }

    const creditDelay = creditFault?.type === "DELAY" ? creditFault.delayMs ?? 350 : 32;

    if (!creditCheck.ok) {
      events.push({
        ...step(creditDelay),
        kind: "OUTBOUND_CALL",
        stage: "CREDIT_LEG",
        target: req.to.institutionId,
        request: creditReqPayload,
        response: {
          status: "REJECTED",
          reasonCode: creditCheck.reasonCode,
          message: creditCheck.message,
          idempotentReplay: false,
        },
        durationMs: creditDelay,
      });
      if (creditFault?.type === "DUPLICATE_DELIVERY") {
        events.push({
          ...step(16),
          kind: "OUTBOUND_CALL",
          stage: "CREDIT_LEG",
          target: req.to.institutionId,
          request: creditReqPayload,
          response: {
            status: "REJECTED",
            reasonCode: creditCheck.reasonCode,
            message: creditCheck.message,
            idempotentReplay: true,
          },
          durationMs: 16,
        });
      }
      stages.push({
        stage: "CREDIT_LEG",
        outcome: "REJECTED",
        at: step(0).at,
        details: `Destination rejected credit with ${creditCheck.reasonCode}: ${creditCheck.message}`,
      });
      const baseTransfer: TransferResponse = {
        networkId, createdAt: new Date().toISOString(), updatedAt: new Date().toISOString(),
        transactionId: txId,
        state: "IN_PROGRESS",
        currentStage: "CREDIT_LEG",
        reasonCode: null,
        emittedBy: null,
        pendingAction: "NONE",
        needsManualReview: false,
        from: req.from,
        to: req.to,
        money: req.money,
        reference: req.reference,
        stageHistory: stages,
        provenance: "SYNTHETIC",
      };
      const result = reverseAppliedDebitAndReject(
        txId,
        baseTransfer,
        amountScaled,
        creditCheck.reasonCode,
        "DESTINATION",
        `Destination rejected credit (${creditCheck.reasonCode}); reversed source debit cleanly`,
        events,
        stages,
        step,
        "REVERSAL",
      );
      state.idempotencyIndex.set(idempotencyKey, { fingerprint, transactionId: txId });
      return result;
    }

    creditCheck.account.balanceScaled += amountScaled;
    markLegApplied(txId, "CREDIT");

    events.push({
      ...step(creditDelay),
      kind: "OUTBOUND_CALL",
      stage: "CREDIT_LEG",
      target: req.to.institutionId,
      request: creditReqPayload,
      response: { status: "COMPLETED", leg: "CREDIT", idempotentReplay: false },
      durationMs: creditDelay,
    });
    if (creditFault?.type === "DUPLICATE_DELIVERY") {
      events.push({
        ...step(16),
        kind: "OUTBOUND_CALL",
        stage: "CREDIT_LEG",
        target: req.to.institutionId,
        request: creditReqPayload,
        response: { status: "COMPLETED", leg: "CREDIT", idempotentReplay: true },
        durationMs: 16,
      });
    }

    events.push({
      ...step(2),
      kind: "STATE_CHANGE",
      stage: "COMPLETION",
      fromState: "IN_PROGRESS",
      toState: "COMPLETED",
    });
    stages.push({
      stage: "CREDIT_LEG",
      outcome: "COMPLETED",
      at: step(0).at,
      details: `Credited ${req.money.amount} ${req.money.currency} at ${req.to.institutionId}`,
    });

    const transfer: TransferResponse = {
      networkId, createdAt: new Date().toISOString(), updatedAt: new Date().toISOString(),
      transactionId: txId,
      state: "COMPLETED",
      currentStage: "COMPLETION",
      reasonCode: null,
      emittedBy: null,
      pendingAction: "NONE",
      needsManualReview: false,
      from: req.from,
      to: req.to,
      money: req.money,
      reference: req.reference,
      stageHistory: stages,
      provenance: "SYNTHETIC",
    };
    state.transfers.set(txId, transfer);
    state.traces.set(txId, events);
    state.idempotencyIndex.set(idempotencyKey, { fingerprint, transactionId: txId });
    return transfer;
  },

  listTransfers(options: TransferListOptions = {}): TransferPage {
    const { networkId, state: transferState, institutionId, simulationRunId, limit = 25, offset = 0 } = options;
    if (!Number.isInteger(limit) || limit < 1 || limit > 100 || !Number.isInteger(offset) || offset < 0) {
      throw new DemoApiError(400, "INVALID_REQUEST", "Invalid pagination bounds.");
    }
    if (simulationRunId !== undefined && (!simulationRunId.trim() || simulationRunId.length > 64)) {
      throw new DemoApiError(400, "INVALID_REQUEST", "Invalid simulationRunId.");
    }
    const matches = Array.from(state.transfers.values())
      .filter((tx) => (!simulationRunId || simulationRunId === "default-run")
        && (!networkId?.trim() || tx.networkId === networkId.trim())
        && (!transferState || tx.state === transferState)
        && (!institutionId?.trim() || tx.from.institutionId === institutionId.trim() || tx.to.institutionId === institutionId.trim()))
      .sort((a, b) => b.createdAt.localeCompare(a.createdAt)
        || b.transactionId.localeCompare(a.transactionId));
    return {
      items: matches.slice(offset, offset + limit).map(({ stageHistory: _stages, ...summary }) => summary),
      total: matches.length, limit, offset,
    };
  },

  getTransfer(transactionId: string): TransferResponse {
    const tx = state.transfers.get(transactionId);
    if (!tx) {
      throw new DemoApiError(404, "NOT_FOUND", `Transfer '${transactionId}' not found.`);
    }
    return tx;
  },

  getTrace(transactionId: string): TraceResponse {
    const events = state.traces.get(transactionId);
    if (!events) {
      throw new DemoApiError(404, "NOT_FOUND", `Trace for '${transactionId}' not found.`);
    }
    return { transactionId, events: [...events] };
  },

  resolveTransfer(transactionId: string): TransferResponse {
    const tx = state.transfers.get(transactionId);
    if (!tx) {
      throw new DemoApiError(404, "NOT_FOUND", `Transfer '${transactionId}' not found.`);
    }
    if (tx.state === "COMPLETED" || tx.state === "REJECTED") {
      return tx;
    }
    if (tx.state !== "UNKNOWN") {
      throw new DemoApiError(
        409,
        "TRANSFER_NOT_RESOLVABLE",
        `Transfer '${transactionId}' is in state '${tx.state}' and cannot be resolved.`,
      );
    }

    const amountScaled = parsePositiveScaledAmount(tx.money.amount);
    const events = state.traces.get(transactionId) ?? [];
    const step = simulatedTimeline(events);

    events.push({ ...step(0), kind: "STAGE", stage: "RESOLUTION" });

    // Pending debit reversal: query reversal status before retrying POST reversal
    if (tx.pendingAction === "REVERSE_DEBIT") {
      return resolvePendingReversal(transactionId, tx, amountScaled, events, step);
    }

    // Unified ADR 0001 sequence: query DEBIT first -> if COMPLETED, query CREDIT ->
    // 200 COMPLETED (reconcile) | 404 (resend CREDIT with <txId>-credit) | REJECTED (REVERSE_DEBIT)
    const debitStatus = queryDemoLegStatus(
      events,
      step,
      tx.from.institutionId,
      transactionId,
      "DEBIT",
      { txId: transactionId, leg: "DEBIT" },
      {
        completedMsg: "Source confirmed DEBIT applied; checking destination CREDIT status",
        notFoundMsg: "Leg not found at source; nothing applied",
      },
    );

    if (debitStatus.kind === "UNAVAILABLE" || debitStatus.kind === "ACCEPTED") {
      return tx;
    }
    if (debitStatus.kind === "REJECTED") {
      return finalizeTransferRejected(
        transactionId,
        tx,
        debitStatus.reasonCode,
        "SOURCE",
        `Source reported DEBIT rejected (${debitStatus.reasonCode}); marked REJECTED`,
        events,
        step,
      );
    }
    if (debitStatus.kind === "NOT_FOUND") {
      return finalizeTransferRejected(
        transactionId,
        tx,
        "FINSIM_TIMEOUT",
        "FINSIM",
        "Source confirmed DEBIT not applied (404); marked REJECTED (FINSIM_TIMEOUT)",
        events,
        step,
      );
    }

    const creditStatus = queryDemoLegStatus(
      events,
      step,
      tx.to.institutionId,
      transactionId,
      "CREDIT",
      { txId: transactionId, leg: "CREDIT" },
      {
        completedMsg:
          "Credit already applied at participant (RESPONSE_LOST_AFTER_PROCESSING); reconciled without duplicate credit",
        notFoundMsg: "Credit leg never arrived; safe to retry with same Idempotency-Key",
      },
    );

    if (creditStatus.kind === "UNAVAILABLE") {
      return tx;
    }
    if (creditStatus.kind === "ACCEPTED") {
      const updated: TransferResponse = {
        ...tx,
        pendingAction: "RETRY_CREDIT",
        currentStage: "RESOLUTION",
        stageHistory: [
          ...tx.stageHistory,
          {
            stage: "RESOLUTION",
            outcome: "UNKNOWN",
            at: step(0).at,
            details: `Destination reported CREDIT status ACCEPTED; awaiting completion`,
          },
        ],
      };
      updated.updatedAt = new Date().toISOString();
      state.transfers.set(transactionId, updated);
      return updated;
    }
    if (creditStatus.kind === "REJECTED") {
      return reverseAppliedDebitAndReject(
        transactionId,
        tx,
        amountScaled,
        creditStatus.reasonCode,
        "DESTINATION",
        `Destination reported CREDIT rejected (${creditStatus.reasonCode}); reversed source debit cleanly`,
        events,
        tx.stageHistory,
        step,
        "RESOLVE_REVERSAL",
      );
    }
    if (creditStatus.kind === "COMPLETED") {
      return finalizeTransferCompleted(
        transactionId,
        tx,
        `Status query confirmed CREDIT already completed at ${tx.to.institutionId}; reconciled without duplicate credit`,
        events,
        step,
      );
    }

    // ADR 0001 Row 4: CREDIT returned 404 -> re-send CREDIT with <transactionId>-credit idempotency key
    const creditKey = `${transactionId}-credit`;
    const resendReqPayload = {
      transactionId,
      idempotencyKey: creditKey,
      leg: "CREDIT",
      accountReference: tx.to.accountReference,
      money: tx.money,
      reference: tx.reference,
      provenance: "SYNTHETIC",
      retry: true,
    };

    const destFault = consumeMatchingFault(tx.to.institutionId, "RESOLVE_CREDIT");
    if (destFault) {
      events.push({
        ...step(5),
        kind: "FAULT_INJECTED",
        stage: "RESOLUTION",
        target: tx.to.institutionId,
        faultId: destFault.faultId,
      });
    }

    const creditCheck = evaluateAccountLeg(
      tx.to.institutionId,
      tx.to.accountReference,
      tx.money.currency,
      "CREDIT",
      amountScaled,
    );
    const creditPostOverride = consumePaymentPostOverride(tx.to.institutionId, creditKey, "CREDIT");

    if (destFault?.type === "TIMEOUT") {
      const processedAfterFault = destFault.behavior === "RESPONSE_LOST_AFTER_PROCESSING";
      const lostAckAfterProcessing =
        processedAfterFault && creditCheck.ok && creditPostOverride === null;
      const rejectedAfterProcessing =
        processedAfterFault && (creditPostOverride?.kind === "REJECTED" || !creditCheck.ok);
      if (lostAckAfterProcessing && !state.appliedLegs.get(transactionId)?.has("CREDIT")) {
        creditCheck.account.balanceScaled += amountScaled;
        markLegApplied(transactionId, "CREDIT");
      } else if (rejectedAfterProcessing) {
        const rejectCode =
          creditPostOverride?.kind === "REJECTED"
            ? creditPostOverride.reasonCode
            : (!creditCheck.ok ? creditCheck.reasonCode : "REJECTED");
        const rejectMsg =
          creditPostOverride?.kind === "REJECTED"
            ? (creditPostOverride.message ?? `Credit rejected (${rejectCode})`)
            : (!creditCheck.ok ? creditCheck.message : `Credit rejected (${rejectCode})`);
        recordRejectedLeg(transactionId, "CREDIT", rejectCode, rejectMsg);
      }
      events.push({
        ...step(120),
        kind: "OUTBOUND_CALL",
        stage: "RESOLUTION",
        target: tx.to.institutionId,
        request: resendReqPayload,
        response: {
          error: "SOCKET_TIMEOUT",
          behavior: destFault.behavior ?? "BEFORE_PROCESSING",
          message: lostAckAfterProcessing
            ? "Injected TIMEOUT (RESPONSE_LOST_AFTER_PROCESSING): CREDIT applied on retry, response lost"
            : rejectedAfterProcessing
              ? "Injected TIMEOUT (RESPONSE_LOST_AFTER_PROCESSING): CREDIT processed and rejected on retry, response lost"
              : "Retried CREDIT timed out; remains UNKNOWN (RETRY_CREDIT)",
        },
        durationMs: 120,
      });
      const updated: TransferResponse = {
        ...tx,
        state: "UNKNOWN",
        currentStage: "RESOLUTION",
        pendingAction: "RETRY_CREDIT",
        needsManualReview: false,
        stageHistory: [
          ...tx.stageHistory,
          {
            stage: "RESOLUTION",
            outcome: "UNKNOWN",
            at: step(0).at,
            details: `Retried CREDIT with key ${creditKey} timed out; awaiting retry resolution`,
          },
        ],
      };
      updated.updatedAt = new Date().toISOString();
      state.transfers.set(transactionId, updated);
      return updated;
    }

    if (creditPostOverride?.kind === "ACCEPTED") {
      events.push({
        ...step(34),
        kind: "OUTBOUND_CALL",
        stage: "RESOLUTION",
        target: tx.to.institutionId,
        request: resendReqPayload,
        response: { status: "ACCEPTED", leg: "CREDIT", provenance: "SYNTHETIC" },
        durationMs: 34,
      });
      const updated: TransferResponse = {
        ...tx,
        state: "UNKNOWN",
        currentStage: "RESOLUTION",
        pendingAction: "RETRY_CREDIT",
        needsManualReview: false,
        stageHistory: [
          ...tx.stageHistory,
          {
            stage: "RESOLUTION",
            outcome: "UNKNOWN",
            at: step(0).at,
            details: `Retried CREDIT returned ACCEPTED; awaiting completion`,
          },
        ],
      };
      updated.updatedAt = new Date().toISOString();
      state.transfers.set(transactionId, updated);
      return updated;
    }

    if (creditPostOverride?.kind === "REJECTED" || !creditCheck.ok) {
      const rejectedCheck = creditCheck.ok ? null : creditCheck;
      const rejectCode =
        creditPostOverride?.kind === "REJECTED"
          ? creditPostOverride.reasonCode
          : (rejectedCheck?.reasonCode ?? "REJECTED");
      const rejectMsg =
        creditPostOverride?.kind === "REJECTED"
          ? (creditPostOverride.message ?? `Credit rejected (${rejectCode})`)
          : (rejectedCheck?.message ?? `Credit rejected (${rejectCode})`);
      events.push({
        ...step(34),
        kind: "OUTBOUND_CALL",
        stage: "RESOLUTION",
        target: tx.to.institutionId,
        request: resendReqPayload,
        response: {
          status: "REJECTED",
          reasonCode: rejectCode,
          message: rejectMsg,
        },
        durationMs: 34,
      });
      return reverseAppliedDebitAndReject(
        transactionId,
        tx,
        amountScaled,
        rejectCode,
        "DESTINATION",
        `Destination rejected retried credit (${rejectCode}); reversed source debit cleanly`,
        events,
        tx.stageHistory,
        step,
        "RESOLVE_REVERSAL",
      );
    }

    const creditResendDelay = destFault?.type === "DELAY" ? destFault.delayMs ?? 350 : 34;
    if (!state.appliedLegs.get(transactionId)?.has("CREDIT")) {
      creditCheck.account.balanceScaled += amountScaled;
      markLegApplied(transactionId, "CREDIT");
    }

    events.push({
      ...step(creditResendDelay),
      kind: "OUTBOUND_CALL",
      stage: "RESOLUTION",
      target: tx.to.institutionId,
      request: resendReqPayload,
      response: { status: "COMPLETED", leg: "CREDIT", forwardRecovery: true, idempotentReplay: false },
      durationMs: creditResendDelay,
    });
    if (destFault?.type === "DUPLICATE_DELIVERY") {
      events.push({
        ...step(16),
        kind: "OUTBOUND_CALL",
        stage: "RESOLUTION",
        target: tx.to.institutionId,
        request: resendReqPayload,
        response: { status: "COMPLETED", leg: "CREDIT", forwardRecovery: true, idempotentReplay: true },
        durationMs: 16,
      });
    }

    return finalizeTransferCompleted(
      transactionId,
      tx,
      `Forward-recovered CREDIT at ${tx.to.institutionId} per ADR 0001`,
      events,
      step,
    );
  },
};
