import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ChevronDown, Clock, FastForward, Lock, X } from "lucide-react";
import { type FormEvent, useEffect, useRef, useState } from "react";
import { ApiClientError } from "@/api/client";
import { useFinSimApi } from "@/api/FinSimApiContext";
import type { AdvanceClockRequest, ConnectionMode } from "@/api/types";
import { useToast } from "@/components/shared/Toast";
import { cn } from "@/lib/utils";
import { mutationNetworkMode } from "@/lib/mutationNetworkMode";
import {
  buildValidatedAdvanceRequest,
  formatOffsetFromBaseline,
  formatVirtualTimestampCompact,
} from "./virtualClockUtils";

const QUICK_JUMPS: { label: string; advanceBy: string }[] = [
  { label: "+15m", advanceBy: "PT15M" },
  { label: "+1h", advanceBy: "PT1H" },
  { label: "+24h", advanceBy: "PT24H" },
];

interface VirtualClockWidgetProps {
  mode: ConnectionMode;
  apiBaseUrl: string;
}

export function VirtualClockWidget({ mode: propMode, apiBaseUrl: propBaseUrl }: VirtualClockWidgetProps) {
  const { api, mode, apiBaseUrl } = useFinSimApi(propMode, propBaseUrl);
  const queryClient = useQueryClient();
  const { showToast } = useToast();

  const [isOpen, setIsOpen] = useState(false);
  const [inputKind, setInputKind] = useState<"advanceBy" | "advanceTo">("advanceBy");
  const [customValue, setCustomValue] = useState("PT1H");
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [guardLockedOverride, setGuardLockedOverride] = useState(false);

  const containerRef = useRef<HTMLDivElement>(null);
  const triggerRef = useRef<HTMLButtonElement>(null);

  const clockQuery = useQuery({
    queryKey: ["clock", mode, apiBaseUrl],
    queryFn: () => api.getClock(),
    refetchInterval: mode === "live" ? 15_000 : false,
    retry: false,
  });

  useEffect(() => {
    setGuardLockedOverride(false);
    setErrorMsg(null);
  }, [mode, apiBaseUrl]);

  useEffect(() => {
    if (!isOpen) return;

    function handleClickOutside(event: MouseEvent) {
      if (containerRef.current && !containerRef.current.contains(event.target as Node)) {
        setIsOpen(false);
      }
    }

    function handleKeyDown(event: KeyboardEvent) {
      if (event.key === "Escape") {
        setIsOpen(false);
        triggerRef.current?.focus();
      }
    }

    document.addEventListener("mousedown", handleClickOutside);
    document.addEventListener("keydown", handleKeyDown);
    return () => {
      document.removeEventListener("mousedown", handleClickOutside);
      document.removeEventListener("keydown", handleKeyDown);
    };
  }, [isOpen]);

  const advanceMutation = useMutation({
    networkMode: mutationNetworkMode(mode),
    mutationFn: (req: AdvanceClockRequest) => api.advanceClock(req),
    onSuccess: (res) => {
      setErrorMsg(null);
      queryClient.invalidateQueries();
      const suffix =
        res.drainedEvents > 0
          ? ` (${res.drainedEvents} scheduled event${res.drainedEvents === 1 ? "" : "s"} drained)`
          : "";
      showToast(
        `Virtual clock advanced to ${formatVirtualTimestampCompact(res.virtualNow)}${suffix}`,
        "info",
      );
    },
    onError: (err) => {
      if (err instanceof ApiClientError) {
        if (err.status === 403 || err.code === "SIMULATION_CONTROL_DISABLED") {
          setGuardLockedOverride(true);
          setErrorMsg(
            "Virtual clock mutation is disabled in this environment (finsim.simulation.control-enabled=false).",
          );
          queryClient.invalidateQueries({ queryKey: ["clock"] });
          return;
        }
        setErrorMsg(err.message);
        return;
      }
      setErrorMsg(err instanceof Error ? err.message : "Failed to advance virtual clock.");
    },
  });

  const clock = clockQuery.data;
  const isReadOnlyProd =
    mode === "live" && (guardLockedOverride || (clock !== undefined && !clock.controlEnabled));
  const isOffline = mode === "live" && clockQuery.isError;
  const canMutate = Boolean(clock) && !isReadOnlyProd && !isOffline && !advanceMutation.isPending;

  const offsetLabel = clock ? formatOffsetFromBaseline(clock.virtualNow, clock.baseline) : null;

  const handleQuickJump = (advanceBy: string) => {
    setErrorMsg(null);
    advanceMutation.mutate({ advanceBy });
  };

  const handleCustomSubmit = (e: FormEvent) => {
    e.preventDefault();
    const { request, error } = buildValidatedAdvanceRequest(
      inputKind,
      customValue,
      clock?.virtualNow,
    );
    if (error || !request) {
      setErrorMsg(error ?? "Invalid virtual clock advance input.");
      return;
    }
    setErrorMsg(null);
    advanceMutation.mutate(request);
  };

  return (
    <div className="lg:relative" ref={containerRef}>
      <button
        ref={triggerRef}
        type="button"
        aria-haspopup="dialog"
        aria-expanded={isOpen}
        onClick={() => setIsOpen((prev) => !prev)}
        title={
          clock
            ? `Virtual Now: ${clock.virtualNow} (Baseline: ${clock.baseline})`
            : "Virtual Clock"
        }
        className={cn(
          "inline-flex items-center gap-1.5 rounded-lg border px-2.5 py-1.5 text-xs font-medium transition",
          isReadOnlyProd
            ? "border-amber-300/70 bg-amber-50/70 text-amber-900 hover:bg-amber-100/70 dark:border-amber-500/40 dark:bg-amber-950/30 dark:text-amber-200 dark:hover:bg-amber-950/50"
            : "border-slate-200 bg-slate-50 text-slate-700 hover:bg-slate-100 dark:border-slate-700 dark:bg-slate-800/80 dark:text-slate-200 dark:hover:bg-slate-800",
        )}
      >
        <Clock className="h-3.5 w-3.5 text-signal-600 dark:text-signal-400" />
        <span className="rounded bg-signal-500/15 px-1.5 py-0.5 font-mono text-[10px] font-semibold uppercase tracking-wide text-signal-700 dark:text-signal-300">
          Virtual
        </span>
        <span className="font-mono text-[11px]">
          {isOffline
            ? "Unavailable"
            : clock
              ? formatVirtualTimestampCompact(clock.virtualNow)
              : "Syncing..."}
        </span>
        {offsetLabel && (
          <span className="rounded bg-emerald-500/15 px-1.5 py-0.5 font-mono text-[10px] font-semibold text-emerald-800 dark:text-emerald-300">
            {offsetLabel}
          </span>
        )}
        {clock && clock.pendingEvents > 0 && (
          <span className="rounded bg-indigo-500/15 px-1.5 py-0.5 font-mono text-[10px] font-semibold text-indigo-700 dark:text-indigo-300">
            {clock.pendingEvents} queued
          </span>
        )}
        {isReadOnlyProd && (
          <span className="inline-flex items-center gap-0.5 rounded bg-amber-500/20 px-1.5 py-0.5 font-mono text-[10px] font-semibold text-amber-800 dark:text-amber-200">
            <Lock className="h-2.5 w-2.5" />
            Read-Only
          </span>
        )}
        <ChevronDown className="h-3 w-3 text-slate-400" />
      </button>

      {isOpen && (
        <div
          role="dialog"
          aria-label="Virtual Clock Controls"
          // Below lg the panel is placed in the page header, which spans the viewport; the trigger may not.
          className="absolute inset-x-4 top-full z-50 ml-auto mt-1.5 max-w-96 rounded-xl border border-slate-200 bg-white p-3.5 shadow-xl dark:border-slate-800 dark:bg-slate-900 lg:left-0 lg:right-auto lg:w-96"
        >
          <div className="mb-2.5 flex items-center justify-between">
            <div className="flex items-center gap-1.5">
              <Clock className="h-3.5 w-3.5 text-signal-600 dark:text-signal-400" />
              <span className="text-xs font-semibold text-slate-900 dark:text-slate-100">
                Virtual Business Clock
              </span>
            </div>
            <button
              type="button"
              aria-label="Close virtual clock popover"
              onClick={() => {
                setIsOpen(false);
                triggerRef.current?.focus();
              }}
              className="rounded p-0.5 text-slate-400 hover:text-slate-600 dark:hover:text-slate-200"
            >
              <X className="h-3.5 w-3.5" />
            </button>
          </div>

          <div className="mb-3 space-y-1.5 rounded-lg border border-slate-200 bg-slate-50 p-2.5 font-mono text-[11px] dark:border-slate-800 dark:bg-slate-950/70">
            <div className="flex items-center justify-between gap-2">
              <span className="text-slate-600 dark:text-slate-400">virtualNow</span>
              <span className="font-semibold text-slate-900 dark:text-slate-100">
                {clock ? clock.virtualNow : isOffline ? "Offline" : "Loading..."}
              </span>
            </div>
            <div className="flex items-center justify-between gap-2">
              <span className="text-slate-600 dark:text-slate-400">baseline (T0)</span>
              <span className="text-slate-700 dark:text-slate-300">
                {clock ? clock.baseline : "-"}
              </span>
            </div>
            <div className="flex items-center justify-between gap-2">
              <span className="text-slate-600 dark:text-slate-400">pendingEvents</span>
              <span className="text-slate-700 dark:text-slate-300">
                {clock ? clock.pendingEvents : "-"}
              </span>
            </div>
            <div className="flex items-center justify-between gap-2">
              <span className="text-slate-600 dark:text-slate-400">controls</span>
              {isReadOnlyProd ? (
                <span className="inline-flex items-center gap-1 font-sans text-[11px] font-semibold text-amber-800 dark:text-amber-300">
                  <Lock className="h-3 w-3" />
                  Read-Only (Prod Guard)
                </span>
              ) : (
                <span className="font-sans text-[11px] font-semibold text-emerald-700 dark:text-emerald-400">
                  Enabled ({mode === "demo" ? "Demo" : "Live"})
                </span>
              )}
            </div>
          </div>

          {isReadOnlyProd && (
            <div className="mb-3 rounded-lg border border-amber-200 bg-amber-50 px-2.5 py-2 text-[11px] text-amber-900 dark:border-amber-500/30 dark:bg-amber-950/40 dark:text-amber-200">
              Time advance is locked because{" "}
              <code className="font-mono">finsim.simulation.control-enabled=false</code>. Read-only
              clock inspection remains active.
            </div>
          )}

          <div className="mb-3">
            <div className="mb-1.5 text-[11px] font-medium text-slate-600 dark:text-slate-400">
              Quick Jump
            </div>
            <div className="grid grid-cols-3 gap-1.5">
              {QUICK_JUMPS.map((jump) => (
                <button
                  key={jump.advanceBy}
                  type="button"
                  disabled={!canMutate}
                  onClick={() => handleQuickJump(jump.advanceBy)}
                  className="inline-flex items-center justify-center gap-1 rounded-lg border border-slate-200 bg-white px-2.5 py-1.5 font-mono text-xs font-semibold text-slate-700 transition hover:bg-slate-100 disabled:cursor-not-allowed disabled:opacity-50 dark:border-slate-700 dark:bg-slate-800 dark:text-slate-200 dark:hover:bg-slate-700"
                >
                  <FastForward className="h-3 w-3 text-signal-600 dark:text-signal-400" />
                  {jump.label}
                </button>
              ))}
            </div>
          </div>

          <form onSubmit={handleCustomSubmit} className="space-y-2 border-t border-slate-100 pt-2.5 dark:border-slate-800">
            <div className="flex items-center justify-between gap-2">
              <span className="text-[11px] font-medium text-slate-600 dark:text-slate-400">
                Custom Advance
              </span>
              <div className="inline-flex rounded-md border border-slate-200 bg-slate-100 p-0.5 text-[10px] dark:border-slate-700 dark:bg-slate-950">
                <button
                  type="button"
                  onClick={() => {
                    setInputKind("advanceBy");
                    setCustomValue("PT1H");
                    setErrorMsg(null);
                  }}
                  className={cn(
                    "rounded px-2 py-0.5 font-mono font-medium transition",
                    inputKind === "advanceBy"
                      ? "bg-white text-slate-900 shadow-sm dark:bg-slate-800 dark:text-slate-100"
                      : "text-slate-600 hover:text-slate-900 dark:text-slate-400 dark:hover:text-slate-200",
                  )}
                >
                  advanceBy
                </button>
                <button
                  type="button"
                  onClick={() => {
                    setInputKind("advanceTo");
                    setCustomValue(clock?.virtualNow ?? "2026-01-02T00:00:00Z");
                    setErrorMsg(null);
                  }}
                  className={cn(
                    "rounded px-2 py-0.5 font-mono font-medium transition",
                    inputKind === "advanceTo"
                      ? "bg-white text-slate-900 shadow-sm dark:bg-slate-800 dark:text-slate-100"
                      : "text-slate-600 hover:text-slate-900 dark:text-slate-400 dark:hover:text-slate-200",
                  )}
                >
                  advanceTo
                </button>
              </div>
            </div>

            <div className="flex gap-1.5">
              <input
                type="text"
                aria-label={
                  inputKind === "advanceBy"
                    ? "ISO-8601 duration (advanceBy)"
                    : "ISO-8601 timestamp (advanceTo)"
                }
                placeholder={
                  inputKind === "advanceBy" ? "e.g. PT30M or P1D" : "e.g. 2026-01-02T00:00:00Z"
                }
                value={customValue}
                onChange={(e) => setCustomValue(e.target.value)}
                disabled={!canMutate}
                className="min-w-0 flex-1 rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 font-mono text-xs disabled:opacity-50 dark:border-slate-700 dark:bg-slate-950"
              />
              <button
                type="submit"
                disabled={!canMutate}
                className="rounded-lg bg-signal-600 px-3 py-1.5 text-xs font-semibold text-white transition hover:bg-signal-700 disabled:cursor-not-allowed disabled:opacity-50 dark:bg-signal-500 dark:text-slate-950 dark:hover:bg-signal-400"
              >
                {advanceMutation.isPending ? "Advancing..." : "Advance"}
              </button>
            </div>

            {errorMsg && (
              <p
                role="alert"
                className="rounded-md border border-rose-200 bg-rose-50 px-2.5 py-1.5 text-[11px] text-rose-700 dark:border-rose-500/30 dark:bg-rose-950/40 dark:text-rose-300"
              >
                {errorMsg}
              </p>
            )}
          </form>
        </div>
      )}
    </div>
  );
}
