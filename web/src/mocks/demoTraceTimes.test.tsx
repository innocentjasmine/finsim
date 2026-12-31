// @vitest-environment jsdom
import { cleanup, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { TraceEventDto } from "@/api/types";
import { TraceWaterfall } from "@/features/traces/TraceWaterfall";
import { loadedTrace } from "@/test/loadedTrace";
import { renderWithProviders } from "@/test/renderWithProviders";
import { demoEngine, resetDemoEngine, setDemoStatusQueryOverride } from "./demoEngine";

const START = Date.UTC(2026, 11, 30, 10, 0, 0);
const KEY = "key-trace-times-001";
const REQUEST = {
  from: { institutionId: "bank-a", accountReference: "ACC-1" },
  to: { institutionId: "bank-b", accountReference: "ACC-2" },
  money: { amount: "50.00", currency: "USD" },
  reference: "TRACE-TIMES",
};

beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"], now: START });
  resetDemoEngine();
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
});

const wall = (event: { at: string }) => Date.parse(event.at);
const virtual = (event: TraceEventDto) => Date.parse(event.virtualAt as string);
const isResolution = (event: TraceEventDto) => event.kind === "STAGE" && event.stage === "RESOLUTION";

function expectNondecreasing(times: number[]) {
  expect(times).toEqual([...times].sort((a, b) => a - b));
}

function sendWithLostReply(leg: "DEBIT" | "CREDIT") {
  demoEngine.addFault({
    target: leg === "DEBIT" ? "bank-a" : "bank-b",
    type: "TIMEOUT",
    stage: leg,
    behavior: "RESPONSE_LOST_AFTER_PROCESSING",
    times: 1,
    probability: 1.0,
  });
  const transfer = demoEngine.createTransfer("sandbox", KEY, REQUEST);
  expect(transfer.state).toBe("UNKNOWN");
  return transfer.transactionId;
}

describe.each(["DEBIT", "CREDIT"] as const)("Demo trace of a lost %s reply", (leg) => {
  // The lost reply alone takes over 100 simulated ms, so the second wait ends before it does.
  it.each([
    ["at once", 0],
    ["after 50 ms", 50],
    ["after a minute", 60_000],
  ])("stays in causal order when resolved %s, twice", (_case, wait) => {
    const id = sendWithLostReply(leg);
    const created = demoEngine.getTrace(id).events;

    // The first resolution finds the participant unavailable.
    const target = leg === "DEBIT" ? "bank-a" : "bank-b";
    setDemoStatusQueryOverride(target, id, leg, { kind: "UNAVAILABLE", once: true });
    vi.setSystemTime(START + wait);
    expect(demoEngine.resolveTransfer(id).state).toBe("UNKNOWN");
    const once = demoEngine.getTrace(id).events;
    vi.setSystemTime(START + 2 * wait);
    const resolved = demoEngine.resolveTransfer(id);
    expect(resolved.state).toBe("COMPLETED");

    const { events } = demoEngine.getTrace(id);
    expect(events.slice(0, once.length)).toEqual(once);
    expect(once.slice(0, created.length)).toEqual(created);
    expect(created.some((event) => event.toState === "UNKNOWN")).toBe(true);
    expect(events.findIndex(isResolution)).toBe(created.length);
    expectNondecreasing(events.map(wall));
    expectNondecreasing(events.map(virtual));
    expectNondecreasing(resolved.stageHistory.map(wall));

    // Each resolution starts at the wall clock, or at the end of what came before it.
    const starts = events.filter(isResolution).map(wall);
    expect(starts).toEqual([
      Math.max(START + wait, wall(created[created.length - 1])),
      Math.max(START + 2 * wait, wall(once[once.length - 1])),
    ]);

    renderWithProviders(
      <TraceWaterfall mode="demo" transfer={resolved} traceQuery={loadedTrace({ transactionId: id, events })} />,
    );
    const shown = screen.getAllByText(/^\+\d+ms$/).map((element) => element.textContent);
    // The time before each resolution is a wait of its own, unless it is too short to be one.
    const waits = [created[created.length - 1], once[once.length - 1]].map((last, turn) => {
      const wait = starts[turn] - wall(last);
      return wait >= 100 ? wait : 0;
    });
    const waitedBefore = (index: number) =>
      (index >= created.length ? waits[0] : 0) + (index >= once.length ? waits[1] : 0);
    expect(shown).toEqual(
      events.map((event, index) => `+${wall(event) - wall(events[0]) - waitedBefore(index)}ms`),
    );
    expect(screen.queryAllByText(/^Waited/)).toHaveLength(waits.filter(Boolean).length);
  });

  it("adds nothing on a replay, and starts over after a reset", () => {
    const id = sendWithLostReply(leg);
    demoEngine.resolveTransfer(id);
    const { events } = demoEngine.getTrace(id);
    expect(demoEngine.createTransfer("sandbox", KEY, REQUEST).transactionId).toBe(id);
    expect(demoEngine.resolveTransfer(id).state).toBe("COMPLETED");
    expect(demoEngine.getTrace(id).events).toEqual(events);

    resetDemoEngine();
    demoEngine.resolveTransfer(sendWithLostReply(leg));
    expect(demoEngine.getTrace(id).events.map((event) => [event.at, event.virtualAt])).toEqual(
      events.map((event) => [event.at, event.virtualAt]),
    );
  });
});

it("labels the times of a Demo trace as simulated, and those of a Live one as wall clock", () => {
  const transfer = demoEngine.createTransfer("sandbox", KEY, REQUEST);
  const trace = demoEngine.getTrace(transfer.transactionId);
  const { at } = trace.events[0];

  const demo = renderWithProviders(<TraceWaterfall mode="demo" transfer={transfer} traceQuery={loadedTrace(trace)} />);
  expect(screen.getAllByTitle(`Simulated time: ${at}`)[0]).toHaveTextContent(/^S /);
  expect(screen.queryByTitle(/Wall Clock/)).not.toBeInTheDocument();
  demo.unmount();

  renderWithProviders(<TraceWaterfall mode="live" transfer={transfer} traceQuery={loadedTrace(trace)} />);
  expect(screen.getAllByTitle(`Wall Clock: ${at}`)[0]).toHaveTextContent(/^W /);
  expect(screen.queryByTitle(/Simulated/)).not.toBeInTheDocument();
});
