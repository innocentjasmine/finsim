import { bindDemoChange, DemoApiError, demoEngine } from "@/mocks/demoEngine";
import { emitApiAuthEvent, isOperatorGuardStatus } from "./readOnlyGuard";
import {
  clockAdvanceShape,
  clockShape,
  directoryShape,
  faultShape,
  institutionShape,
  listOf,
  networkShape,
  type ResponseShape,
  traceShape,
  transferPageShape,
  transferShape,
} from "./responseShapes";
import type {
  AdvanceClockRequest,
  AdvanceClockResponse,
  ConnectionMode,
  CreateTransferRequest,
  ErrorResponse,
  FaultRuleDto,
  Institution,
  Network,
  NetworkDirectory,
  RegisterInstitutionRequest,
  TraceResponse,
  TransferResponse,
  TransferPage,
  TransferListOptions,
  VirtualClockState,
} from "./types";

export const API_BASE_STORAGE_KEY = "finsim.apiBaseUrl";
export const OPERATOR_TOKEN_STORAGE_KEY = "finsim.operatorToken";
/** A health check without an answer fails after this time; the state shown would be the last one until then. */
const HEALTH_TIMEOUT_MS = 10_000;

export interface CreateTransferResult {
  transfer: TransferResponse;
  status: number;
  replayed: boolean;
}

let inMemoryOperatorToken = "";
// Holds an API base URL whose browser storage write failed; lost on page refresh by design.
let sessionOnlyApiBaseUrl: string | null = null;

function getSessionStorage(): Storage | null {
  if (typeof window === "undefined") {
    return null;
  }
  try {
    return window.sessionStorage ?? null;
  } catch {
    return null;
  }
}

export function getStoredOperatorToken(storage?: Storage): string {
  if (storage) {
    try {
      return storage.getItem(OPERATOR_TOKEN_STORAGE_KEY)?.trim() ?? "";
    } catch {
      return "";
    }
  }
  if (inMemoryOperatorToken) {
    return inMemoryOperatorToken;
  }
  const sessionStore = getSessionStorage();
  if (sessionStore) {
    try {
      const val = sessionStore.getItem(OPERATOR_TOKEN_STORAGE_KEY)?.trim() ?? "";
      if (val) {
        inMemoryOperatorToken = val;
        return val;
      }
    } catch {
      // Ignore sessionStorage read errors; memory still serves this tab.
    }
  }
  return "";
}

export function setStoredOperatorToken(token: string, storage?: Storage): void {
  const normalized = token.trim();
  if (!storage) {
    inMemoryOperatorToken = normalized;
  }
  const targetStorage = storage ?? getSessionStorage();
  if (targetStorage) {
    try {
      if (normalized) {
        targetStorage.setItem(OPERATOR_TOKEN_STORAGE_KEY, normalized);
      } else {
        targetStorage.removeItem(OPERATOR_TOKEN_STORAGE_KEY);
      }
    } catch {
      // Ignore storage quota or restricted storage errors; memory holds the token.
    }
  }
}

export function clearStoredOperatorToken(storage?: Storage): void {
  if (!storage) {
    inMemoryOperatorToken = "";
  }
  setStoredOperatorToken("", storage);
}

export function getStoredApiBaseUrl(): string {
  if (sessionOnlyApiBaseUrl !== null) return sessionOnlyApiBaseUrl;
  try {
    if (typeof window !== "undefined" && window.localStorage) {
      const val = window.localStorage.getItem(API_BASE_STORAGE_KEY);
      if (val !== null) return val;
    }
  } catch {
    // Storage access can be denied (DOMException); fall back to the build-time base URL.
  }
  return import.meta.env.VITE_API_BASE_URL ?? "";
}

/**
 * Persists the API base URL. Returns true only when the browser storage write succeeded.
 * When it fails, the URL is kept in memory for this page session only and false is returned,
 * so callers must not report the connection as saved.
 */
export function setStoredApiBaseUrl(url: string): boolean {
  try {
    if (typeof window !== "undefined" && window.localStorage) {
      window.localStorage.setItem(API_BASE_STORAGE_KEY, url);
      sessionOnlyApiBaseUrl = null;
      return true;
    }
  } catch {
    // Storage access or write was denied; fall through to the session-only value.
  }
  sessionOnlyApiBaseUrl = url;
  return false;
}

export class ApiClientError extends Error {
  readonly status: number;
  readonly code: string;

  constructor(status: number, code: string, message: string) {
    super(message);
    this.status = status;
    this.code = code;
  }
}

function parseJson(text: string): unknown {
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

function wrapDemo<T>(fn: () => T): Promise<T> {
  return new Promise((resolve, reject) => {
    setTimeout(() => {
      try {
        resolve(fn());
      } catch (e) {
        if (e instanceof DemoApiError) {
          reject(new ApiClientError(e.status, e.code, e.message));
        } else {
          reject(e);
        }
      }
    }, 90);
  });
}

// Reads need no binding: one that runs after a reset returns the new state.
function wrapDemoChange<T>(change: () => T): Promise<T> {
  return wrapDemo(bindDemoChange(change));
}

export interface FinSimApiOptions {
  operatorToken?: string;
}

export function createFinSimApi(
  mode: ConnectionMode,
  baseUrlOverride?: string,
  optionsOrToken?: FinSimApiOptions | string,
) {
  const isDemo = mode === "demo";
  const rawBase =
    baseUrlOverride !== undefined ? baseUrlOverride : getStoredApiBaseUrl();
  const apiBase = rawBase.replace(/\/+$/, "");
  const rawToken =
    typeof optionsOrToken === "string"
      ? optionsOrToken
      : optionsOrToken?.operatorToken !== undefined
        ? optionsOrToken.operatorToken
        : getStoredOperatorToken();
  const operatorToken = rawToken.trim();

  function apiUrl(path: string): string {
    return `${apiBase}${path}`;
  }

  /** A `shape` of null stands for an operation whose documented success is a 204. */
  async function requestJsonWithStatus<T>(
    path: string,
    shape: ResponseShape | null,
    init?: RequestInit,
  ): Promise<{ data: T; status: number }> {
    const method = (init?.method ?? "GET").toUpperCase();
    const authHeaders: Record<string, string> =
      !isDemo && operatorToken
        ? { Authorization: `Bearer ${operatorToken}` }
        : {};

    const res = await fetch(apiUrl(path), {
      ...init,
      headers: {
        "Content-Type": "application/json",
        ...authHeaders,
        ...init?.headers,
      },
    });

    const text = await res.text();
    const data = parseJson(text);

    if (!res.ok) {
      const err =
        data && typeof data === "object" ? (data as ErrorResponse) : null;
      const code = err?.code ?? `HTTP_${res.status}`;
      const fallbackMessage = text.trim() || res.statusText || "Request failed";
      const message = err?.message ?? fallbackMessage;
      if (isOperatorGuardStatus(res.status, code)) {
        emitApiAuthEvent({
          type: "guard_rejected",
          status: res.status,
          code,
          message,
          path,
          hasToken: Boolean(operatorToken),
        });
      }
      throw new ApiClientError(res.status, code, message);
    }

    const isWrite = method !== "GET" && method !== "HEAD";
    const isExpected = shape ? shape(data) : res.status === 204;
    if (!isExpected) {
      throw new ApiClientError(
        res.status,
        "INVALID_RESPONSE",
        `The answer to ${method} ${path} is not the one FinSim documents. ${
          isWrite ? "The change may have been applied: check before you send it again. " : ""
        }Check the Live API Base URL.`,
      );
    }

    if (isWrite && path !== "/api/v1/clock/advance") {
      emitApiAuthEvent({
        type: "mutation_succeeded",
        path,
        hasToken: Boolean(operatorToken),
      });
    }
    return { data: (shape ? data : undefined) as T, status: res.status };
  }

  async function requestJson<T>(
    path: string,
    shape: ResponseShape | null,
    init?: RequestInit,
  ): Promise<T> {
    const result = await requestJsonWithStatus<T>(path, shape, init);
    return result.data;
  }

  return {
    /** Resolves only for a healthy finsim-api; the error says what is wrong otherwise. */
    async checkHealth(): Promise<true> {
      if (isDemo) return true;
      const server = apiBase || "this site";
      let res: Response;
      let text: string;
      try {
        res = await fetch(apiUrl("/actuator/health"), {
          method: "GET",
          headers: { Accept: "application/json" },
          signal: AbortSignal.timeout(HEALTH_TIMEOUT_MS),
        });
        text = await res.text();
      } catch {
        throw new Error(
          `No answer from ${server}. Check that finsim-api runs there and allows this origin.`,
        );
      }
      const body = parseJson(text) as { status?: unknown; message?: unknown } | null;
      if (res.ok && body?.status === "UP") return true;
      if (typeof body?.status === "string") {
        throw new Error(`finsim-api at ${server} reports its health as ${body.status}.`);
      }
      if (res.ok) {
        throw new Error(
          `${apiBase || "This site"} answered, but not as a FinSim API. Set the Live API Base URL to a running finsim-api.`,
        );
      }
      throw new Error(
        typeof body?.message === "string"
          ? body.message
          : `The health check of ${server} answered HTTP ${res.status}.`,
      );
    },

    listInstitutions(): Promise<Institution[]> {
      return isDemo
        ? wrapDemo(() => demoEngine.listInstitutions())
        : requestJson<Institution[]>("/api/v1/institutions", listOf(institutionShape));
    },

    registerInstitution(req: RegisterInstitutionRequest): Promise<Institution> {
      return isDemo
        ? wrapDemoChange(() => demoEngine.registerInstitution(req))
        : requestJson<Institution>("/api/v1/institutions", institutionShape, {
            method: "POST",
            body: JSON.stringify(req),
          });
    },

    listNetworks(): Promise<Network[]> {
      return isDemo
        ? wrapDemo(() => demoEngine.listNetworks())
        : requestJson<Network[]>("/api/v1/networks", listOf(networkShape));
    },

    getNetworkDirectory(networkId: string): Promise<NetworkDirectory> {
      return isDemo
        ? wrapDemo(() => demoEngine.getNetworkDirectory(networkId))
        : requestJson<NetworkDirectory>(
            `/api/v1/networks/${encodeURIComponent(networkId)}/directory`,
            directoryShape,
          );
    },

    addNetworkMember(networkId: string, institutionId: string): Promise<Network> {
      return isDemo
        ? wrapDemoChange(() => demoEngine.addNetworkMember(networkId, institutionId))
        : requestJson<Network>(
            `/api/v1/networks/${encodeURIComponent(networkId)}/members`,
            networkShape,
            {
              method: "POST",
              body: JSON.stringify({ institutionId }),
            },
          );
    },

    listFaults(): Promise<FaultRuleDto[]> {
      return isDemo
        ? wrapDemo(() => demoEngine.listFaults())
        : requestJson<FaultRuleDto[]>("/api/v1/faults", listOf(faultShape));
    },

    addFault(rule: FaultRuleDto): Promise<FaultRuleDto> {
      return isDemo
        ? wrapDemoChange(() => demoEngine.addFault(rule))
        : requestJson<FaultRuleDto>("/api/v1/faults", faultShape, {
            method: "POST",
            body: JSON.stringify(rule),
          });
    },

    deleteFault(faultId: string): Promise<void> {
      return isDemo
        ? wrapDemoChange(() => demoEngine.deleteFault(faultId))
        : requestJson<void>(`/api/v1/faults/${encodeURIComponent(faultId)}`, null, {
            method: "DELETE",
          });
    },

    clearFaults(): Promise<void> {
      return isDemo
        ? wrapDemoChange(() => demoEngine.clearFaults())
        : requestJson<void>("/api/v1/faults", null, {
            method: "DELETE",
          });
    },

    createTransferWithMeta(
      networkId: string,
      idempotencyKey: string,
      body: CreateTransferRequest,
    ): Promise<CreateTransferResult> {
      return isDemo
        ? wrapDemoChange(() => demoEngine.createTransferWithStatus(networkId, idempotencyKey, body))
        : requestJsonWithStatus<TransferResponse>(
            `/api/v1/networks/${encodeURIComponent(networkId)}/transfers`,
              transferShape,
            {
              method: "POST",
              headers: { "Idempotency-Key": idempotencyKey },
              body: JSON.stringify(body),
            },
          ).then(({ data, status }) => ({
            transfer: data,
            status,
            replayed: status === 200,
          }));
    },

    createTransfer(
      networkId: string,
      idempotencyKey: string,
      body: CreateTransferRequest,
    ): Promise<TransferResponse> {
      return isDemo
        ? wrapDemoChange(() => demoEngine.createTransfer(networkId, idempotencyKey, body))
        : requestJson<TransferResponse>(
            `/api/v1/networks/${encodeURIComponent(networkId)}/transfers`,
              transferShape,
            {
              method: "POST",
              headers: { "Idempotency-Key": idempotencyKey },
              body: JSON.stringify(body),
            },
          );
    },

    listTransfers(options: TransferListOptions = {}): Promise<TransferPage> {
      const params = new URLSearchParams();
      Object.entries(options).forEach(([key, value]) => {
        if (value !== undefined) params.set(key, String(value));
      });
      const query = params.toString();
      return isDemo
        ? wrapDemo(() => demoEngine.listTransfers(options))
        : requestJson<TransferPage>(
            `/api/v1/transfers${query ? `?${query}` : ""}`,
            transferPageShape,
          );
    },

    getTransfer(transactionId: string): Promise<TransferResponse> {
      return isDemo
        ? wrapDemo(() => demoEngine.getTransfer(transactionId))
        : requestJson<TransferResponse>(
            `/api/v1/transfers/${encodeURIComponent(transactionId)}`,
            transferShape,
          );
    },

    getTrace(transactionId: string): Promise<TraceResponse> {
      return isDemo
        ? wrapDemo(() => demoEngine.getTrace(transactionId))
        : requestJson<TraceResponse>(
            `/api/v1/transfers/${encodeURIComponent(transactionId)}/trace`,
            traceShape,
          );
    },

    resolveTransfer(transactionId: string): Promise<TransferResponse> {
      return isDemo
        ? wrapDemoChange(() => demoEngine.resolveTransfer(transactionId))
        : requestJson<TransferResponse>(
            `/api/v1/transfers/${encodeURIComponent(transactionId)}/resolve`,
            transferShape,
            { method: "POST" },
          );
    },

    getClock(): Promise<VirtualClockState> {
      return isDemo
        ? wrapDemo(() => demoEngine.getClock())
        : requestJson<VirtualClockState>("/api/v1/clock", clockShape);
    },

    advanceClock(req: AdvanceClockRequest): Promise<AdvanceClockResponse> {
      return isDemo
        ? wrapDemoChange(() => demoEngine.advanceClock(req))
        : requestJson<AdvanceClockResponse>("/api/v1/clock/advance", clockAdvanceShape, {
            method: "POST",
            body: JSON.stringify(req),
          });
    },
  };
}
