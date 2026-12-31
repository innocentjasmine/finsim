import {
  AlertTriangle,
  ArrowRight,
  Check,
  ChevronDown,
  ChevronRight,
  ChevronsUpDown,
  Clock,
  Copy,
  Download,
  FastForward,
  RefreshCw,
  ShieldAlert,
  Terminal,
  X,
} from "lucide-react";
import { Fragment, useEffect, useMemo, useRef, useState } from "react";
import { useFinSimApi } from "@/api/FinSimApiContext";
import type {
  ConnectionMode,
  StageEntryDto,
  TraceEventDto,
  TransferResponse,
  TransferState,
} from "@/api/types";
import { formatElapsed, formatVirtualTimestampCompact } from "@/components/clock/virtualClockUtils";
import { StateBadge } from "@/components/shared/StateBadge";
import { useToast } from "@/components/shared/Toast";
import type { TraceQuery } from "@/features/traces/useTransferTrace";
import { buildTraceCliCommand, cn, formatMoney, formatTimestamp } from "@/lib/utils";

function StateLifecycleStepper({
  state,
  stageHistory,
  traceEvents,
}: {
  state: TransferState;
  stageHistory?: StageEntryDto[];
  traceEvents?: TraceEventDto[];
}) {
  const isTerminal = ["COMPLETED", "UNKNOWN", "REJECTED"].includes(state);
  const terminalState = isTerminal ? state : "TERMINAL";
  const traversedUnknown =
    state !== "UNKNOWN" &&
    ((stageHistory ?? []).some((entry) => entry.outcome === "UNKNOWN") ||
      (traceEvents ?? []).some(
        (ev) =>
          ev.kind === "STATE_CHANGE" &&
          (ev.fromState === "UNKNOWN" || ev.toState === "UNKNOWN"),
      ));

  const getStepStatus = (stepName: "CREATED" | "ACCEPTED" | "IN_PROGRESS") => {
    if (state === "COMPLETED" || state === "UNKNOWN" || state === "REJECTED") {
      return "completed";
    }
    if (stepName === "CREATED") {
      return state === "CREATED" ? "current" : "completed";
    }
    if (stepName === "ACCEPTED") {
      if (state === "CREATED") return "upcoming";
      return state === "ACCEPTED" ? "current" : "completed";
    }
    if (stepName === "IN_PROGRESS") {
      return state === "IN_PROGRESS" ? "current" : "upcoming";
    }
    return "upcoming";
  };

  const steps = [
    { name: "CREATED" as const, label: "CREATED" },
    { name: "ACCEPTED" as const, label: "ACCEPTED" },
    { name: "IN_PROGRESS" as const, label: "IN_PROGRESS" },
  ];

  return (
    <div className="flex flex-wrap items-center gap-1.5 rounded-lg border border-slate-200 bg-slate-50/80 px-3 py-2 text-xs dark:border-slate-800 dark:bg-slate-950/60">
      <span className="mr-1 text-[10px] font-semibold uppercase tracking-wider text-slate-600 dark:text-slate-400">
        Lifecycle
      </span>
      {steps.map((st) => {
        const status = getStepStatus(st.name);
        return (
          <div key={st.name} className="flex items-center gap-1.5">
            <span
              className={cn(
                "inline-flex items-center gap-1 rounded-md px-2 py-0.5 font-mono text-[11px] font-medium transition motion-reduce:transition-none",
                status === "completed" &&
                  "border border-emerald-500/20 bg-emerald-500/10 text-emerald-800 dark:text-emerald-400",
                status === "current" &&
                  "border border-sky-500/30 bg-sky-500/15 text-sky-800 ring-1 ring-sky-500/30 dark:text-sky-300",
                status === "upcoming" &&
                  "border border-transparent bg-slate-100 text-slate-600 dark:bg-slate-900 dark:text-slate-400",
              )}
            >
              {status === "completed" && <Check className="h-3 w-3" />}
              {status === "current" && (
                <span className="h-1.5 w-1.5 rounded-full bg-sky-500 animate-pulse motion-reduce:animate-none" />
              )}
              {st.label}
            </span>
            <ChevronRight className="h-3 w-3 text-slate-300 dark:text-slate-700" />
          </div>
        );
      })}

      {traversedUnknown && (
        <div className="flex items-center gap-1.5">
          <span
            className="inline-flex items-center gap-1 rounded-md border border-amber-500/30 bg-amber-500/10 px-2 py-0.5 font-mono text-[11px] font-medium text-amber-800 dark:text-amber-300"
            title="Transfer paused in UNKNOWN for ADR 0001 reconciliation before settling"
          >
            <AlertTriangle className="h-3 w-3" />
            UNKNOWN
          </span>
          <ChevronRight className="h-3 w-3 text-slate-300 dark:text-slate-700" />
        </div>
      )}

      {/* Terminal Step */}
      <span
        className={cn(
          "inline-flex items-center gap-1 rounded-md px-2 py-0.5 font-mono text-[11px] font-semibold transition motion-reduce:transition-none",
          terminalState === "COMPLETED" &&
            "border border-emerald-500/40 bg-emerald-500/15 text-emerald-800 ring-1 ring-emerald-500/20 dark:text-emerald-300",
          terminalState === "UNKNOWN" &&
            "border border-amber-500/40 bg-amber-500/15 text-amber-800 ring-1 ring-amber-500/20 dark:text-amber-300",
          terminalState === "REJECTED" &&
            "border border-rose-500/40 bg-rose-500/15 text-rose-800 ring-1 ring-rose-500/20 dark:text-rose-300",
          terminalState === "TERMINAL" &&
            "border border-transparent bg-slate-100 text-slate-600 dark:bg-slate-900 dark:text-slate-400",
        )}
      >
        {terminalState === "COMPLETED" && <Check className="h-3 w-3" />}
        {terminalState === "UNKNOWN" && <AlertTriangle className="h-3 w-3" />}
        {terminalState === "REJECTED" && <X className="h-3 w-3" />}
        {terminalState === "TERMINAL" ? "COMPLETED | UNKNOWN" : terminalState}
      </span>
    </div>
  );
}

/**
 * How long an UNKNOWN transfer waited before each event for its next resolution step, in ms. Such a
 * wait is no work of a participant. The gaps inside a run stay below the shortest wait counted here.
 */
export function waitsInUnknown(events: TraceEventDto[], simulated: boolean): number[] {
  let unknown = false;
  return events.map((event, idx) => {
    let wait = 0;
    if (unknown && (event.kind === "STAGE" || event.kind === "TIME_ADVANCED")) {
      const previous = events[idx - 1];
      // The server stamps a call when it starts, the Demo engine when it ends.
      const callMs = simulated ? 0 : (previous.durationMs ?? 0);
      wait = new Date(event.at).getTime() - new Date(previous.at).getTime() - callMs;
    }
    if (event.kind === "STATE_CHANGE") unknown = event.toState === "UNKNOWN";
    return wait >= 100 ? wait : 0;
  });
}

interface TraceWaterfallProps {
  mode: ConnectionMode;
  transfer: TransferResponse;
  traceQuery: TraceQuery;
  onResolve?: (transactionId: string) => void;
  resolving?: boolean;
}

export function TraceWaterfall({
  mode: propMode,
  transfer,
  traceQuery,
  onResolve,
  resolving,
}: TraceWaterfallProps) {
  const { mode, apiBaseUrl } = useFinSimApi(propMode);
  const [expandedIndices, setExpandedIndices] = useState<Set<number>>(new Set());
  const [copiedCurl, setCopiedCurl] = useState(false);
  const [copiedCli, setCopiedCli] = useState(false);
  const curlTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const cliTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const { showToast } = useToast();

  useEffect(() => {
    return () => {
      if (curlTimerRef.current !== null) {
        clearTimeout(curlTimerRef.current);
      }
      if (cliTimerRef.current !== null) {
        clearTimeout(cliTimerRef.current);
      }
    };
  }, []);

  // The Demo engine adds simulated latencies to the wall clock.
  const simulated = mode === "demo";
  const trace = traceQuery.data;
  const events = trace?.events ?? [];
  const waits = waitsInUnknown(events, simulated);
  let waited = 0;
  const maxDuration = Math.max(1, ...events.map((e) => e.durationMs ?? 0));

  const firstEventTimestamp = useMemo(() => {
    return events.length > 0 ? new Date(events[0].at).getTime() : 0;
  }, [events]);

  const expandableIndices = useMemo(() => {
    return events
      .map((e, idx) => (e.request !== undefined || e.response !== undefined ? idx : -1))
      .filter((idx) => idx !== -1);
  }, [events]);

  const hasVirtualClocks = useMemo(
    () => events.some((e) => Boolean(e.virtualAt) || e.kind === "TIME_ADVANCED"),
    [events],
  );

  const allExpanded =
    expandableIndices.length > 0 &&
    expandableIndices.every((idx) => expandedIndices.has(idx));

  const toggleExpandAll = () => {
    if (allExpanded) {
      setExpandedIndices(new Set());
    } else {
      setExpandedIndices(new Set(expandableIndices));
    }
  };

  const handleToggleRow = (idx: number) => {
    setExpandedIndices((prev) => {
      const next = new Set(prev);
      if (next.has(idx)) {
        next.delete(idx);
      } else {
        next.add(idx);
      }
      return next;
    });
  };

  const handleExportJson = () => {
    const payload = JSON.stringify({ transfer, trace }, null, 2);
    const blob = new Blob([payload], { type: "application/json" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = `${transfer.transactionId}-trace.json`;
    a.click();
    URL.revokeObjectURL(url);
    showToast("Trace exported to JSON", "info");
  };

  const handleCopyCurl = async () => {
    if (mode === "demo") return;
    try {
      const origin =
        apiBaseUrl.trim() ||
        (typeof window !== "undefined" ? window.location.origin : "http://localhost:8080");
      const base = origin.replace(/\/+$/, "");
      const cmd = `curl -s ${base}/api/v1/transfers/${transfer.transactionId}/trace | jq`;
      if (!navigator.clipboard?.writeText) throw new Error("Clipboard access is unavailable");
      await navigator.clipboard.writeText(cmd);
      setCopiedCurl(true);
      showToast("cURL command copied to clipboard", "info");
      if (curlTimerRef.current !== null) {
        clearTimeout(curlTimerRef.current);
      }
      curlTimerRef.current = setTimeout(() => {
        curlTimerRef.current = null;
        setCopiedCurl(false);
      }, 1800);
    } catch {
      showToast("Could not copy cURL command. Check clipboard permissions and try again.", "error");
    }
  };

  const handleCopyCli = async () => {
    try {
      const cmd = buildTraceCliCommand(transfer.transactionId, mode === "live" ? apiBaseUrl : "");
      if (!navigator.clipboard?.writeText) throw new Error("Clipboard access is unavailable");
      await navigator.clipboard.writeText(cmd);
      setCopiedCli(true);
      showToast("finsim CLI command copied to clipboard", "info");
      if (cliTimerRef.current !== null) {
        clearTimeout(cliTimerRef.current);
      }
      cliTimerRef.current = setTimeout(() => {
        cliTimerRef.current = null;
        setCopiedCli(false);
      }, 1800);
    } catch {
      showToast("Could not copy CLI command. Check clipboard permissions and try again.", "error");
    }
  };

  return (
    <div className="flex flex-col gap-4 rounded-xl border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
      {/* Header */}
      <div className="flex flex-wrap items-start justify-between gap-3 border-b border-slate-200 pb-3 dark:border-slate-800">
        <div className="space-y-1">
          <div className="flex flex-wrap items-center gap-2">
            <span className="font-mono text-sm font-semibold text-slate-900 dark:text-slate-100">
              {transfer.transactionId}
            </span>
            <StateBadge state={transfer.state} />
            {transfer.reasonCode && (
              <span className="rounded bg-rose-500/10 px-2 py-0.5 font-mono text-xs text-rose-800 dark:text-rose-300">
                {transfer.reasonCode}
                {transfer.emittedBy ? ` (${transfer.emittedBy})` : ""}
              </span>
            )}
          </div>
          <div className="flex flex-wrap items-center gap-2 font-mono text-xs text-slate-500 dark:text-slate-400">
            <span>
              {transfer.from.institutionId}:{transfer.from.accountReference}
            </span>
            <ArrowRight className="h-3.5 w-3.5" />
            <span>
              {transfer.to.institutionId}:{transfer.to.accountReference}
            </span>
            <span className="text-slate-300 dark:text-slate-700">|</span>
            <span className="tabular-nums font-semibold text-slate-800 dark:text-slate-200">
              {formatMoney(transfer.money.amount, transfer.money.currency)}
            </span>
            <span className="text-slate-300 dark:text-slate-700">|</span>
            <span>ref: {transfer.reference}</span>
          </div>
        </div>

        <div className="flex flex-col items-end gap-1">
          <div className="flex flex-wrap items-center justify-end gap-2">
            <button
              type="button"
              onClick={handleCopyCli}
              className="inline-flex items-center gap-1.5 rounded-lg border border-slate-200 px-2.5 py-1.5 text-xs font-medium text-slate-700 transition motion-reduce:transition-none hover:bg-slate-100 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
            >
              <Terminal className="h-3.5 w-3.5" />
              {copiedCli ? "Copied CLI" : "Copy CLI"}
            </button>
            <button
              type="button"
              onClick={handleCopyCurl}
              disabled={mode === "demo"}
              className="inline-flex items-center gap-1.5 rounded-lg border border-slate-200 px-2.5 py-1.5 text-xs font-medium text-slate-700 transition motion-reduce:transition-none hover:bg-slate-100 disabled:cursor-not-allowed disabled:opacity-50 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
            >
              <Copy className="h-3.5 w-3.5" />
              {copiedCurl ? "Copied cURL" : "Copy cURL"}
            </button>
            <button
              type="button"
              onClick={handleExportJson}
              className="inline-flex items-center gap-1.5 rounded-lg border border-slate-200 px-2.5 py-1.5 text-xs font-medium text-slate-700 transition motion-reduce:transition-none hover:bg-slate-100 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
            >
              <Download className="h-3.5 w-3.5" />
              Export JSON
            </button>
          </div>
          {mode === "demo" && (
            <p className="text-[11px] text-slate-600 dark:text-slate-400" role="note">
              cURL copying is available in Live Mode only.
            </p>
          )}
        </div>
      </div>

      {/* State Lifecycle Stepper */}
      <StateLifecycleStepper
        state={transfer.state}
        stageHistory={transfer.stageHistory}
        traceEvents={trace?.events}
      />

      {/* ADR 0001 UNKNOWN Reconciliation Banner */}
      {transfer.state === "UNKNOWN" && (
        <div className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-amber-500/40 bg-amber-500/10 p-3">
          <div className="flex items-start gap-2.5">
            <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-amber-500" />
            <div className="space-y-0.5 text-xs">
              <p className="font-semibold text-amber-800 dark:text-amber-200">
                Outcome uncertain — retries blocked (409 RECONCILIATION_REQUIRED)
              </p>
              <p className="text-amber-800 dark:text-amber-300/90">
                Pending action:{" "}
                <span className="font-mono font-semibold">
                  {transfer.pendingAction}
                </span>
                . Run ADR 0001 resolution to query participants for ground truth.
              </p>
            </div>
          </div>
          {onResolve && (
            <button
              type="button"
              disabled={resolving}
              onClick={() => onResolve(transfer.transactionId)}
              className="inline-flex items-center gap-1.5 rounded-lg bg-amber-500 px-3 py-1.5 text-xs font-semibold text-slate-950 transition motion-reduce:transition-none hover:bg-amber-400 disabled:opacity-50"
            >
              <RefreshCw className={cn("h-3.5 w-3.5", resolving && "animate-spin motion-reduce:animate-none")} />
              {resolving ? "Resolving..." : "Resolve Transfer"}
            </button>
          )}
        </div>
      )}

      {/* Trace Timeline Waterfall */}
      <div className="space-y-1.5">
        <div className="flex items-center justify-between text-[11px] font-medium uppercase tracking-wider text-slate-600 dark:text-slate-400">
          <div className="flex flex-wrap items-center gap-2">
            <span>Execution Trace{trace && ` (${events.length} events)`}</span>
            {trace && traceQuery.isFetching && (
              <span role="status" className="normal-case tracking-normal">
                Refreshing…
              </span>
            )}
            {hasVirtualClocks && (
              <span
                className="inline-flex items-center gap-1 rounded border border-indigo-500/30 bg-indigo-500/10 px-1.5 py-0.5 font-mono text-[10px] font-medium normal-case tracking-normal text-indigo-600 dark:text-indigo-300"
                title={`Events include both ${simulated ? "simulated time" : "Wall Clock"} (at) and deterministic Virtual Clock (virtualAt) timestamps`}
              >
                <Clock className="h-3 w-3" />
                Two-Clocks ({simulated ? "Simulated" : "Wall"} + Virtual)
              </span>
            )}
            {expandableIndices.length > 0 && (
              <button
                type="button"
                onClick={toggleExpandAll}
                className="inline-flex items-center gap-1 rounded border border-slate-200 bg-slate-50 px-2 py-0.5 font-sans text-[10px] font-medium text-slate-600 transition motion-reduce:transition-none hover:bg-slate-100 dark:border-slate-700 dark:bg-slate-800 dark:text-slate-300 dark:hover:bg-slate-700"
              >
                <ChevronsUpDown className="h-3 w-3" />
                {allExpanded ? "Collapse All" : "Expand All"}
              </button>
            )}
          </div>
          <span>Latency</span>
        </div>

        {traceQuery.error && (
          <div
            role="alert"
            className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-amber-500/30 bg-amber-500/10 px-3 py-2 font-mono text-xs text-amber-800 dark:text-amber-300"
          >
            <span>
              Could not fetch trace for {transfer.transactionId}: {traceQuery.error.message}
              {trace && " The events below may be out of date."}
            </span>
            <button
              type="button"
              disabled={traceQuery.isFetching}
              onClick={() => void traceQuery.refetch()}
              className="inline-flex items-center gap-1.5 rounded-lg border border-amber-500/40 px-2.5 py-1 font-sans font-semibold hover:bg-amber-500/10 disabled:opacity-50"
            >
              <RefreshCw className="h-3.5 w-3.5" />
              Retry
            </button>
          </div>
        )}

        {!trace ? (
          traceQuery.isPending && (
            <p
              role="status"
              className="rounded-lg border border-dashed border-slate-300 p-4 text-center text-xs text-slate-600 dark:border-slate-700 dark:text-slate-400"
            >
              {traceQuery.failureCount + traceQuery.errorUpdateCount > 0
                ? "Could not fetch the trace yet, retrying…"
                : "Loading trace…"}
            </p>
          )
        ) : events.length === 0 ? (
          <p className="rounded-lg border border-dashed border-slate-300 p-4 text-center text-xs text-slate-600 dark:border-slate-700 dark:text-slate-400">
            No trace events recorded yet.
          </p>
        ) : (
          <div className="divide-y divide-slate-100 rounded-lg border border-slate-200 dark:divide-slate-800/80 dark:border-slate-800">
            {events.map((ev, idx) => {
              const wait = waits[idx];
              waited += wait;
              const elapsedMs =
                firstEventTimestamp > 0
                  ? Math.max(0, new Date(ev.at).getTime() - firstEventTimestamp - waited)
                  : 0;

              return (
                <Fragment key={`${ev.at}-${idx}`}>
                  {wait > 0 && (
                    <p className="flex items-center gap-1.5 bg-amber-500/5 px-3 py-1.5 text-[11px] text-amber-800 dark:text-amber-300">
                      <Clock className="h-3.5 w-3.5 shrink-0" />
                      Waited {formatElapsed(wait) ?? `${wait}ms`} in UNKNOWN before the next step (not
                      participant latency)
                    </p>
                  )}
                  <TraceRow
                    event={ev}
                    elapsedMs={elapsedMs}
                    simulated={simulated}
                    maxDuration={maxDuration}
                    expanded={expandedIndices.has(idx)}
                    onToggle={() => handleToggleRow(idx)}
                  />
                </Fragment>
              );
            })}
          </div>
        )}
      </div>
    </div>
  );
}

export function formatTimeAdvancedLabel(event: TraceEventDto): string {
  const req =
    event.request && typeof event.request === "object"
      ? (event.request as Record<string, unknown>)
      : undefined;
  const res =
    event.response && typeof event.response === "object"
      ? (event.response as Record<string, unknown>)
      : undefined;

  const advanceBy = typeof req?.advanceBy === "string" ? req.advanceBy : undefined;
  const advanceTo = typeof req?.advanceTo === "string" ? req.advanceTo : undefined;
  const virtualNow =
    typeof res?.virtualNow === "string"
      ? res.virtualNow
      : typeof req?.virtualNow === "string"
        ? req.virtualNow
        : event.virtualAt;
  const firedEvents =
    typeof res?.firedEvents === "number"
      ? res.firedEvents
      : typeof req?.firedScheduledEvents === "number"
        ? req.firedScheduledEvents
        : undefined;

  const delta = advanceBy ? `+${advanceBy}` : advanceTo ? `→ ${advanceTo}` : "advanced";
  const targetClock = virtualNow ? `→ ${virtualNow}` : "";
  const firedSuffix = firedEvents !== undefined && firedEvents > 0 ? ` (${firedEvents} fired)` : "";
  return `${event.target ?? "virtual-clock"} ${delta} ${targetClock}${firedSuffix}`.trim();
}

function TraceRow({
  event,
  elapsedMs,
  simulated,
  maxDuration,
  expanded,
  onToggle,
}: {
  event: TraceEventDto;
  elapsedMs: number;
  simulated: boolean;
  maxDuration: number;
  expanded: boolean;
  onToggle: () => void;
}) {
  const hasPayload = Boolean(event.request || event.response);
  const barPct = event.durationMs
    ? Math.max(8, Math.round((event.durationMs / maxDuration) * 100))
    : 0;
  const isTimeAdvanced = event.kind === "TIME_ADVANCED";

  return (
    <div className="text-xs">
      <button
        type="button"
        disabled={!hasPayload}
        onClick={onToggle}
        className={cn(
          "grid w-full grid-cols-1 gap-1.5 px-3 py-2 text-left transition motion-reduce:transition-none sm:grid-cols-[148px_138px_1fr_110px] sm:items-center sm:gap-2",
          hasPayload && "hover:bg-slate-50 dark:hover:bg-slate-800/60",
          event.kind === "FAULT_INJECTED" && "bg-rose-500/5",
          isTimeAdvanced && "border-y border-indigo-500/20 bg-indigo-500/5",
        )}
      >
        <div className="flex flex-wrap items-baseline gap-x-2 sm:flex-col sm:gap-x-0 text-left">
          <span
            className="font-mono text-[11px] font-semibold tabular-nums text-slate-700 dark:text-slate-300"
            title="Time since the first event, without the waits in UNKNOWN"
          >
            +{elapsedMs}ms
          </span>
          <span
            className="font-mono text-[9px] tabular-nums text-slate-600 dark:text-slate-400"
            title={`${simulated ? "Simulated time" : "Wall Clock"}: ${event.at}`}
          >
            {simulated ? "S" : "W"} {formatTimestamp(event.at)}
          </span>
          {event.virtualAt && (
            <span
              className="font-mono text-[9px] tabular-nums text-indigo-600 dark:text-indigo-400"
              title={`Virtual Clock: ${event.virtualAt}`}
            >
              V {formatVirtualTimestampCompact(event.virtualAt)}
            </span>
          )}
        </div>

        <span className="flex items-center gap-1 font-mono text-[11px] font-semibold">
          {hasPayload ? (
            expanded ? (
              <ChevronDown className="h-3.5 w-3.5 text-slate-400" />
            ) : (
              <ChevronRight className="h-3.5 w-3.5 text-slate-400" />
            )
          ) : (
            <span className="w-3.5" />
          )}
          <span
            className={cn(
              event.kind === "FAULT_INJECTED" && "text-rose-700 dark:text-rose-500",
              event.kind === "OUTBOUND_CALL" && "text-sky-700 dark:text-sky-500",
              event.kind === "STATE_CHANGE" && "text-emerald-700 dark:text-emerald-500",
              event.kind === "STAGE" && "text-slate-500 dark:text-slate-400",
              isTimeAdvanced && "text-indigo-600 dark:text-indigo-400",
            )}
          >
            {event.kind}
          </span>
        </span>

        <span className="truncate font-mono text-[11px] text-slate-700 dark:text-slate-200">
          {event.kind === "STATE_CHANGE" && (
            <span>
              {event.stage && `${event.stage}: `}
              {event.fromState ?? "INIT"} →{" "}
              <strong>{event.toState}</strong>
            </span>
          )}
          {event.kind === "FAULT_INJECTED" && (
            <span className="inline-flex items-center gap-1 text-rose-700 dark:text-rose-500">
              <ShieldAlert className="h-3.5 w-3.5" />
              {event.target} ({event.faultId})
            </span>
          )}
          {event.kind === "OUTBOUND_CALL" && (
            <span>
              {event.stage && `${event.stage} `}→ <strong>{event.target}</strong>
            </span>
          )}
          {event.kind === "STAGE" && <span>{event.stage}</span>}
          {isTimeAdvanced && (
            <span
              className="inline-flex items-center gap-1 text-indigo-700 dark:text-indigo-300"
              title={formatTimeAdvancedLabel(event)}
            >
              <FastForward className="h-3.5 w-3.5 shrink-0" />
              <span className="truncate">{formatTimeAdvancedLabel(event)}</span>
            </span>
          )}
        </span>

        <div className="flex items-center justify-end gap-2">
          {event.durationMs !== undefined && (
            <>
              <div className="h-1.5 w-12 overflow-hidden rounded-full bg-slate-200 dark:bg-slate-800">
                <div
                  className="h-full rounded-full bg-sky-500"
                  style={{ width: `${barPct}%` }}
                />
              </div>
              <span className="tabular-nums font-mono text-[11px] text-slate-600 dark:text-slate-400">
                {event.durationMs}ms
              </span>
            </>
          )}
        </div>
      </button>

      {expanded && hasPayload && (
        <div className="grid gap-2 border-t border-slate-100 bg-slate-50 p-3 dark:border-slate-800 dark:bg-slate-950/70 md:grid-cols-2">
          {event.request !== undefined && (
            <div>
              <div className="mb-1 font-mono text-[10px] font-semibold uppercase text-slate-600 dark:text-slate-400">
                Request
              </div>
              <pre className="max-h-48 overflow-auto rounded-lg bg-slate-900 p-2.5 font-mono text-[11px] text-slate-200">
                {JSON.stringify(event.request, null, 2)}
              </pre>
            </div>
          )}
          {event.response !== undefined && (
            <div>
              <div className="mb-1 font-mono text-[10px] font-semibold uppercase text-slate-600 dark:text-slate-400">
                Response
              </div>
              <pre className="max-h-48 overflow-auto rounded-lg bg-slate-900 p-2.5 font-mono text-[11px] text-slate-200">
                {JSON.stringify(event.response, null, 2)}
              </pre>
            </div>
          )}
        </div>
      )}
    </div>
  );
}
