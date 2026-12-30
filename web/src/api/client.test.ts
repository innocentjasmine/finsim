import { afterEach, describe, expect, it, vi } from "vitest";
import { formatTimeAdvancedLabel } from "../features/traces/TraceWaterfall";
import {
  ApiClientError,
  clearStoredOperatorToken,
  createFinSimApi,
  getStoredOperatorToken,
  OPERATOR_TOKEN_STORAGE_KEY,
  setStoredOperatorToken,
} from "./client";
import { type ApiAuthEvent, subscribeApiAuthEvents } from "./readOnlyGuard";

describe("createFinSimApi error handling", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("throws ApiClientError with plain-text fallback when server returns non-JSON 403", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(
        new Response("Invalid CORS request", {
          status: 403,
          statusText: "Forbidden",
          headers: { "Content-Type": "text/plain" },
        }),
      ),
    );

    const api = createFinSimApi("live", "https://finsim.example.com");

    await expect(
      api.createTransfer("sandbox", "key-1", {
        from: { institutionId: "bank-a", accountReference: "ACC-1" },
        to: { institutionId: "bank-b", accountReference: "ACC-2" },
        money: { amount: "10.00", currency: "USD" },
        reference: "TEST",
      }),
    ).rejects.toMatchObject({
      name: "Error",
      status: 403,
      code: "HTTP_403",
      message: "Invalid CORS request",
    });
  });

  it("preserves structured backend ErrorResponse code and message for JSON errors", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(
        new Response(
          JSON.stringify({
            code: "RECONCILIATION_REQUIRED",
            message: "Transfer outcome is UNKNOWN",
          }),
          {
            status: 409,
            statusText: "Conflict",
            headers: { "Content-Type": "application/json" },
          },
        ),
      ),
    );

    const api = createFinSimApi("live", "https://finsim.example.com");

    try {
      await api.getTransfer("tx-123");
      expect.unreachable("Expected ApiClientError");
    } catch (err) {
      expect(err).toBeInstanceOf(ApiClientError);
      expect((err as ApiClientError).status).toBe(409);
      expect((err as ApiClientError).code).toBe("RECONCILIATION_REQUIRED");
      expect((err as ApiClientError).message).toBe("Transfer outcome is UNKNOWN");
    }
  });

  it("serializes fault stage and behavior on POST /api/v1/faults and decodes virtualAt/TIME_ADVANCED traces", async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            faultId: "flt-9",
            target: "bank-b",
            type: "TIMEOUT",
            stage: "CREDIT",
            behavior: "RESPONSE_LOST_AFTER_PROCESSING",
            probability: 1.0,
            times: 1,
          }),
          { status: 201, headers: { "Content-Type": "application/json" } },
        ),
      )
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            transactionId: "tx-vc-1",
            events: [
              {
                at: "2026-12-03T10:00:00Z",
                virtualAt: "2026-01-01T00:00:00Z",
                kind: "STAGE",
                stage: "created",
              },
              {
                at: "2026-12-03T10:00:01Z",
                virtualAt: "2026-01-08T00:00:00Z",
                kind: "TIME_ADVANCED",
                stage: "advance_time",
                target: "virtual-clock",
                request: {
                  previousVirtualTime: "2026-01-01T00:00:00Z",
                  virtualNow: "2026-01-08T00:00:00Z",
                  advanceBy: "P7D",
                  firedScheduledEvents: 2,
                },
                response: {
                  virtualNow: "2026-01-08T00:00:00Z",
                  firedEvents: 2,
                },
              },
            ],
          }),
          { status: 200, headers: { "Content-Type": "application/json" } },
        ),
      );

    vi.stubGlobal("fetch", fetchMock);
    const api = createFinSimApi("live", "https://finsim.example.com");

    const rule = await api.addFault({
      target: "bank-b",
      type: "TIMEOUT",
      stage: "CREDIT",
      behavior: "RESPONSE_LOST_AFTER_PROCESSING",
      times: 1,
      probability: 1.0,
    });
    expect(rule.stage).toBe("CREDIT");
    expect(rule.behavior).toBe("RESPONSE_LOST_AFTER_PROCESSING");

    const trace = await api.getTrace("tx-vc-1");
    expect(trace.events).toHaveLength(2);
    expect(trace.events[1].kind).toBe("TIME_ADVANCED");
    expect(trace.events[1].virtualAt).toBe("2026-01-08T00:00:00Z");
    expect(formatTimeAdvancedLabel(trace.events[1])).toBe(
      "virtual-clock +P7D → 2026-01-08T00:00:00Z (2 fired)",
    );
  });

  it("calls GET /api/v1/clock and POST /api/v1/clock/advance in live mode and handles 403 prod guard", async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            virtualNow: "2026-01-01T00:00:00Z",
            baseline: "2026-01-01T00:00:00Z",
            pendingEvents: 2,
            controlEnabled: true,
          }),
          { status: 200, headers: { "Content-Type": "application/json" } },
        ),
      )
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            previousVirtualTime: "2026-01-01T00:00:00Z",
            virtualNow: "2026-01-01T01:00:00Z",
            drainedEvents: 1,
          }),
          { status: 200, headers: { "Content-Type": "application/json" } },
        ),
      )
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            code: "SIMULATION_CONTROL_DISABLED",
            message: "Simulation control is disabled in this environment",
          }),
          { status: 403, headers: { "Content-Type": "application/json" } },
        ),
      );

    vi.stubGlobal("fetch", fetchMock);
    const api = createFinSimApi("live", "https://finsim.example.com");

    const clock = await api.getClock();
    expect(clock.pendingEvents).toBe(2);
    expect(clock.controlEnabled).toBe(true);

    const advanced = await api.advanceClock({ advanceBy: "PT1H" });
    expect(advanced.virtualNow).toBe("2026-01-01T01:00:00Z");
    expect(advanced.drainedEvents).toBe(1);

    await expect(api.advanceClock({ advanceBy: "PT15M" })).rejects.toMatchObject({
      status: 403,
      code: "SIMULATION_CONTROL_DISABLED",
    });
  });

  it("supports virtual clock inspection and advancement in demo mode", async () => {
    const api = createFinSimApi("demo");
    const initial = await api.getClock();
    expect(initial.baseline).toBe("2026-01-01T00:00:00.000Z");
    expect(initial.controlEnabled).toBe(true);

    const jumped = await api.advanceClock({ advanceBy: "PT15M" });
    expect(jumped.virtualNow).toBe("2026-01-01T00:15:00.000Z");
    const after = await api.getClock();
    expect(after.virtualNow).toBe("2026-01-01T00:15:00.000Z");
  });

  it("dispatches atomic DELETE /api/v1/faults via clearFaults() in live mode", async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(new Response(null, { status: 204 }));
    vi.stubGlobal("fetch", fetchMock);

    const api = createFinSimApi("live", "https://finsim.example.com");
    await expect(api.clearFaults()).resolves.toBeUndefined();

    expect(fetchMock).toHaveBeenCalledWith(
      "https://finsim.example.com/api/v1/faults",
      expect.objectContaining({ method: "DELETE" }),
    );
  });
});

function createMockStorage(): Storage {
  const map = new Map<string, string>();
  return {
    get length() {
      return map.size;
    },
    clear() {
      map.clear();
    },
    getItem(key: string) {
      return map.get(key) ?? null;
    },
    key(index: number) {
      return Array.from(map.keys())[index] ?? null;
    },
    removeItem(key: string) {
      map.delete(key);
    },
    setItem(key: string, value: string) {
      map.set(key, value);
    },
  };
}

describe("operator bearer token & Read-Only guard integration (#214)", () => {
  afterEach(() => {
    clearStoredOperatorToken();
    vi.unstubAllGlobals();
  });

  it("attaches Authorization: Bearer <token> in live mode when token is configured", async () => {
    const fetchMock = vi.fn().mockResolvedValue(
      new Response(
        JSON.stringify({
          faultId: "flt-auth-1",
          target: "bank-b",
          type: "TIMEOUT",
          probability: 1.0,
          times: 1,
        }),
        { status: 201, headers: { "Content-Type": "application/json" } },
      ),
    );
    vi.stubGlobal("fetch", fetchMock);

    const api = createFinSimApi("live", "https://finsim.example.com", {
      operatorToken: "  secret-operator-token-32-chars-minimum  ",
    });

    await api.addFault({
      target: "bank-b",
      type: "TIMEOUT",
      probability: 1.0,
      times: 1,
    });

    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [, init] = fetchMock.mock.calls[0] as [string, RequestInit];
    expect(init.headers).toMatchObject({
      "Content-Type": "application/json",
      Authorization: "Bearer secret-operator-token-32-chars-minimum",
    });
  });

  it("omits Authorization header when token is empty", async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValue(new Response(JSON.stringify([]), { status: 200 }));
    vi.stubGlobal("fetch", fetchMock);

    const api = createFinSimApi("live", "https://finsim.example.com");
    await api.listNetworks();

    const [, init] = fetchMock.mock.calls[0] as [string, RequestInit];
    expect((init.headers as Record<string, string>).Authorization).toBeUndefined();
  });

  it("falls back without throwing when reading localStorage is denied", async () => {
    vi.resetModules();
    const client = await import("./client");
    vi.stubGlobal("window", {
      get localStorage(): Storage {
        throw new DOMException("Storage access denied", "SecurityError");
      },
    });

    expect(client.setStoredApiBaseUrl("https://finsim.example.com")).toBe(false);
    expect(client.getStoredApiBaseUrl()).toBe("https://finsim.example.com");
  });

  it("keeps the API base URL session-only when writing localStorage is denied", async () => {
    vi.resetModules();
    let client = await import("./client");
    const readableStorage = createMockStorage();
    readableStorage.setItem = () => {
      throw new DOMException("Quota exceeded", "QuotaExceededError");
    };
    vi.stubGlobal("window", { localStorage: readableStorage });

    expect(client.setStoredApiBaseUrl("https://finsim.example.com")).toBe(false);
    expect(client.getStoredApiBaseUrl()).toBe("https://finsim.example.com");

    // A page refresh reloads the module; the unsaved URL must not come back.
    vi.resetModules();
    client = await import("./client");
    expect(client.getStoredApiBaseUrl()).toBe("");
  });

  it("stores operator token only in sessionStorage/memory and never in localStorage", () => {
    const localMock = createMockStorage();
    const sessionMock = createMockStorage();
    vi.stubGlobal("window", {
      localStorage: localMock,
      sessionStorage: sessionMock,
    });

    setStoredOperatorToken("  tok-1234567890  ");

    expect(getStoredOperatorToken()).toBe("tok-1234567890");
    expect(sessionMock.getItem(OPERATOR_TOKEN_STORAGE_KEY)).toBe("tok-1234567890");
    expect(localMock.length).toBe(0);
    expect(localMock.getItem(OPERATOR_TOKEN_STORAGE_KEY)).toBeNull();

    clearStoredOperatorToken();
    expect(getStoredOperatorToken()).toBe("");
    expect(sessionMock.getItem(OPERATOR_TOKEN_STORAGE_KEY)).toBeNull();
    expect(localMock.length).toBe(0);
  });

  it("emits guard_rejected on 401/403 ADMIN_DISABLED and mutation_succeeded after unlocked mutation", async () => {
    const events: ApiAuthEvent[] = [];
    const unsubscribe = subscribeApiAuthEvents((ev) => events.push(ev));

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            code: "ADMIN_DISABLED",
            message: "This administrative endpoint is disabled on this deployment",
          }),
          { status: 403, headers: { "Content-Type": "application/json" } },
        ),
      )
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            code: "SIMULATION_CONTROL_DISABLED",
            message: "Virtual clock control disabled",
          }),
          { status: 403, headers: { "Content-Type": "application/json" } },
        ),
      )
      .mockResolvedValueOnce(new Response("Unauthorized", { status: 401 }))
      .mockResolvedValueOnce(new Response(null, { status: 204 }));
    vi.stubGlobal("fetch", fetchMock);

    const unauthApi = createFinSimApi("live", "https://finsim.example.com");
    await expect(
      unauthApi.addFault({ target: "bank-b", type: "TIMEOUT", probability: 1 }),
    ).rejects.toMatchObject({ status: 403, code: "ADMIN_DISABLED" });

    // Clock guard should NOT trigger admin Read-Only banner event (VirtualClockWidget handles it)
    await expect(unauthApi.advanceClock({ advanceBy: "PT1H" })).rejects.toMatchObject({
      status: 403,
      code: "SIMULATION_CONTROL_DISABLED",
    });

    const badTokenApi = createFinSimApi("live", "https://finsim.example.com", {
      operatorToken: "wrong-token",
    });
    await expect(
      badTokenApi.addNetworkMember("sandbox", "bank-c"),
    ).rejects.toMatchObject({ status: 401 });

    const validTokenApi = createFinSimApi("live", "https://finsim.example.com", {
      operatorToken: "valid-operator-token-32chars-minimum",
    });
    await expect(validTokenApi.clearFaults()).resolves.toBeUndefined();

    unsubscribe();

    expect(events).toEqual([
      {
        type: "guard_rejected",
        status: 403,
        code: "ADMIN_DISABLED",
        message: "This administrative endpoint is disabled on this deployment",
        path: "/api/v1/faults",
        hasToken: false,
      },
      {
        type: "guard_rejected",
        status: 401,
        code: "HTTP_401",
        message: "Unauthorized",
        path: "/api/v1/networks/sandbox/members",
        hasToken: true,
      },
      {
        type: "mutation_succeeded",
        path: "/api/v1/faults",
        hasToken: true,
      },
    ]);
  });

  it("preserves HTTP 201 creation vs 200 replay status in createTransferWithMeta", async () => {
    const payload = {
      transactionId: "tx-meta-1",
      state: "COMPLETED",
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-2" },
      money: { amount: "25.00", currency: "USD" },
      reference: "META-1",
      stageHistory: [],
      provenance: "SYNTHETIC",
    };
    vi.stubGlobal(
      "fetch",
      vi
        .fn()
        .mockResolvedValueOnce(
          new Response(JSON.stringify(payload), {
            status: 201,
            headers: { "Content-Type": "application/json" },
          }),
        )
        .mockResolvedValueOnce(
          new Response(JSON.stringify(payload), {
            status: 200,
            headers: { "Content-Type": "application/json" },
          }),
        ),
    );

    const api = createFinSimApi("live", "https://finsim.example.com");
    const req = {
      from: { institutionId: "bank-a", accountReference: "ACC-1" },
      to: { institutionId: "bank-b", accountReference: "ACC-2" },
      money: { amount: "25.00", currency: "USD" },
      reference: "META-1",
    };

    const created = await api.createTransferWithMeta("sandbox", "meta-key-01", req);
    expect(created.status).toBe(201);
    expect(created.replayed).toBe(false);
    expect(created.transfer.transactionId).toBe("tx-meta-1");

    const replayed = await api.createTransferWithMeta("sandbox", "meta-key-01", req);
    expect(replayed.status).toBe(200);
    expect(replayed.replayed).toBe(true);
    expect(replayed.transfer.transactionId).toBe("tx-meta-1");
  });
});
