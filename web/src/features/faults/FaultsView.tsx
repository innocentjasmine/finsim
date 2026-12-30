import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Plus, Trash2 } from "lucide-react";
import { useState } from "react";
import { getStoredOperatorToken } from "@/api/client";
import { useFinSimApi } from "@/api/FinSimApiContext";
import { formatMutationError, isOperatorGuardError } from "@/api/readOnlyGuard";
import type { ConnectionMode, FaultBehavior, FaultStage, FaultType } from "@/api/types";
import { MutationAlert } from "@/components/shared/MutationAlert";
import { FaultBadge } from "@/components/shared/StateBadge";
import { useToast } from "@/components/shared/Toast";

const FAULT_STAGE_OPTIONS: { value: FaultStage; label: string }[] = [
  { value: "DEBIT", label: "DEBIT (source debit leg)" },
  { value: "DEBIT_SOURCE", label: "DEBIT_SOURCE" },
  { value: "CREDIT", label: "CREDIT (destination credit leg)" },
  { value: "CREDIT_DESTINATION", label: "CREDIT_DESTINATION" },
  { value: "RESOLVE_CREDIT", label: "RESOLVE_CREDIT (resolution status/retry)" },
  { value: "REVERSAL", label: "REVERSAL" },
  { value: "RESOLVE_REVERSAL", label: "RESOLVE_REVERSAL" },
];

/**
 * An empty seed means "no seed". Any other text must parse to a safe integer,
 * otherwise Number() silently rounds it (e.g. 9007199254740993 -> 9007199254740992).
 */
function isSafeSeedInput(raw: string): boolean {
  const trimmed = raw.trim();
  if (!trimmed) return true;
  return Number.isSafeInteger(Number(trimmed));
}

interface FaultsViewProps {
  mode: ConnectionMode;
  onOpenLiveAuth?: () => void;
}

export function FaultsView({ mode: propMode, onOpenLiveAuth }: FaultsViewProps) {
  const { api, mode, apiBaseUrl } = useFinSimApi(propMode);
  const queryClient = useQueryClient();
  const { showToast } = useToast();

  const [target, setTarget] = useState("bank-b");
  const [type, setType] = useState<FaultType>("TIMEOUT");
  const [stage, setStage] = useState<FaultStage | "">("");
  const [behavior, setBehavior] = useState<FaultBehavior>("BEFORE_PROCESSING");
  const [times, setTimes] = useState("1");
  const [delayMs, setDelayMs] = useState("500");
  const [probability, setProbability] = useState("1.0");
  const [seed, setSeed] = useState("");
  const [errorState, setErrorState] = useState<{ message: string; isAuthGuard: boolean } | null>(
    null,
  );

  const handleMutationError = (err: unknown, fallback: string) => {
    const isAuthGuard = isOperatorGuardError(err);
    const msg = formatMutationError(err, fallback, Boolean(getStoredOperatorToken()));
    setErrorState({ message: msg, isAuthGuard });
    showToast(msg, isAuthGuard ? "warning" : "error");
  };

  const faultsQuery = useQuery({
    queryKey: ["faults", mode, apiBaseUrl],
    queryFn: () => api.listFaults(),
  });

  const institutionsQuery = useQuery({
    queryKey: ["institutions", mode, apiBaseUrl],
    queryFn: () => api.listInstitutions(),
  });

  const addMutation = useMutation({
    mutationFn: () =>
      api.addFault({
        target,
        type,
        stage: stage || undefined,
        behavior: type === "TIMEOUT" ? behavior : undefined,
        times: times ? Number(times) : undefined,
        delayMs: type === "DELAY" && delayMs ? Number(delayMs) : undefined,
        probability: probability ? Number(probability) : 1.0,
        seed: seed.trim() ? Number(seed) : undefined,
      }),
    onSuccess: () => {
      setErrorState(null);
      queryClient.invalidateQueries({ queryKey: ["faults", mode, apiBaseUrl] });
    },
    onError: (err) => handleMutationError(err, "Failed to add fault"),
  });

  const deleteMutation = useMutation({
    mutationFn: (faultId: string) => api.deleteFault(faultId),
    onSuccess: () => {
      setErrorState(null);
      queryClient.invalidateQueries({ queryKey: ["faults", mode, apiBaseUrl] });
    },
    onError: (err) => handleMutationError(err, "Failed to remove fault"),
  });

  const clearAllMutation = useMutation({
    mutationFn: () => api.clearFaults(),
    onSuccess: () => {
      setErrorState(null);
      queryClient.invalidateQueries({ queryKey: ["faults", mode, apiBaseUrl] });
    },
    onError: (err) => handleMutationError(err, "Failed to clear faults"),
  });

  const faults = faultsQuery.data ?? [];
  const institutions = institutionsQuery.data ?? [];

  return (
    <div className="grid gap-4 lg:grid-cols-3">
      {errorState && (
        <div className="lg:col-span-3">
          <MutationAlert
            message={errorState.message}
            isAuthGuard={errorState.isAuthGuard}
            mode={mode}
            onOpenLiveAuth={onOpenLiveAuth}
          />
        </div>
      )}
      <div className="space-y-3 rounded-xl border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
        <h2 className="text-sm font-semibold text-slate-900 dark:text-slate-100">
          Add Fault Rule
        </h2>

        <label htmlFor="fault-target" className="block space-y-1 text-xs">
          <span className="text-slate-600 dark:text-slate-400">Target Institution</span>
          <select
            id="fault-target"
            name="target"
            value={target}
            onChange={(e) => setTarget(e.target.value)}
            className="w-full rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 font-mono text-xs dark:border-slate-700 dark:bg-slate-950"
          >
            {(institutions.length ? institutions : [{ id: "bank-a" }, { id: "bank-b" }]).map(
              (i) => (
                <option key={i.id} value={i.id}>
                  {i.id}
                </option>
              ),
            )}
          </select>
        </label>

        <label htmlFor="fault-type" className="block space-y-1 text-xs">
          <span className="text-slate-600 dark:text-slate-400">Fault Type</span>
          <select
            id="fault-type"
            name="type"
            value={type}
            onChange={(e) => {
              const nextType = e.target.value as FaultType;
              setType(nextType);
              if (nextType !== "TIMEOUT") {
                setBehavior("BEFORE_PROCESSING");
              }
            }}
            className="w-full rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 font-mono text-xs dark:border-slate-700 dark:bg-slate-950"
          >
            <option value="TIMEOUT">TIMEOUT</option>
            <option value="DELAY">DELAY</option>
            <option value="DUPLICATE_DELIVERY">DUPLICATE_DELIVERY</option>
          </select>
        </label>

        <label htmlFor="fault-stage" className="block space-y-1 text-xs">
          <span className="text-slate-600 dark:text-slate-400">Workflow Stage (optional)</span>
          <select
            id="fault-stage"
            name="stage"
            value={stage}
            onChange={(e) => setStage(e.target.value as FaultStage | "")}
            className="w-full rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 font-mono text-xs dark:border-slate-700 dark:bg-slate-950"
          >
            <option value="">All stages (wildcard)</option>
            {FAULT_STAGE_OPTIONS.map((opt) => (
              <option key={opt.value} value={opt.value}>
                {opt.label}
              </option>
            ))}
          </select>
        </label>

        <label htmlFor="fault-behavior" className="block space-y-1 text-xs">
          <span className="text-slate-600 dark:text-slate-400">Delivery Behavior</span>
          <select
            id="fault-behavior"
            name="behavior"
            value={behavior}
            onChange={(e) => setBehavior(e.target.value as FaultBehavior)}
            disabled={type !== "TIMEOUT"}
            className="w-full rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 font-mono text-xs disabled:opacity-60 dark:border-slate-700 dark:bg-slate-950"
          >
            <option value="BEFORE_PROCESSING">BEFORE_PROCESSING (fail before leg executes)</option>
            <option value="RESPONSE_LOST_AFTER_PROCESSING" disabled={type !== "TIMEOUT"}>
              RESPONSE_LOST_AFTER_PROCESSING (execute leg, lose ACK)
            </option>
          </select>
          {type !== "TIMEOUT" && (
            <span className="block text-[11px] text-slate-600 dark:text-slate-400">
              RESPONSE_LOST_AFTER_PROCESSING is supported for TIMEOUT faults only.
            </span>
          )}
        </label>

        <div className="grid grid-cols-2 gap-2">
          <label htmlFor="fault-times" className="space-y-1 text-xs">
            <span className="text-slate-600 dark:text-slate-400">Times (optional)</span>
            <input
              id="fault-times"
              name="times"
              type="number"
              min={1}
              value={times}
              onChange={(e) => setTimes(e.target.value)}
              className="tabular-nums w-full rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 font-mono text-xs dark:border-slate-700 dark:bg-slate-950"
            />
          </label>
          <label htmlFor="fault-probability" className="space-y-1 text-xs">
            <span className="text-slate-600 dark:text-slate-400">Probability (0–1)</span>
            <input
              id="fault-probability"
              name="probability"
              type="number"
              step="0.1"
              min={0}
              max={1}
              value={probability}
              onChange={(e) => setProbability(e.target.value)}
              className="tabular-nums w-full rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 font-mono text-xs dark:border-slate-700 dark:bg-slate-950"
            />
          </label>
        </div>

        <label htmlFor="fault-seed" className="block space-y-1 text-xs">
          <span className="text-slate-600 dark:text-slate-400">PRNG Seed (optional, deterministic)</span>
          <input
            id="fault-seed"
            name="seed"
            type="number"
            placeholder="e.g. 42"
            value={seed}
            onChange={(e) => setSeed(e.target.value)}
            className="tabular-nums w-full rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 font-mono text-xs dark:border-slate-700 dark:bg-slate-950"
          />
        </label>

        {type === "DELAY" && (
          <label htmlFor="fault-delay-ms" className="block space-y-1 text-xs">
            <span className="text-slate-600 dark:text-slate-400">Delay (ms)</span>
            <input
              id="fault-delay-ms"
              name="delayMs"
              type="number"
              min={50}
              step={50}
              value={delayMs}
              onChange={(e) => setDelayMs(e.target.value)}
              className="tabular-nums w-full rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 font-mono text-xs dark:border-slate-700 dark:bg-slate-950"
            />
          </label>
        )}

        <button
          type="button"
          disabled={addMutation.isPending}
          onClick={() => {
            if (!isSafeSeedInput(seed)) {
              setErrorState({
                message: `PRNG seed must be an integer within the JavaScript safe range (±9007199254740991); "${seed.trim()}" would be rounded before it reaches the server.`,
                isAuthGuard: false,
              });
              return;
            }
            addMutation.mutate();
          }}
          className="inline-flex w-full items-center justify-center gap-1.5 rounded-lg bg-rose-600 px-3 py-2 text-xs font-semibold text-white hover:bg-rose-500 disabled:opacity-50"
        >
          <Plus className="h-3.5 w-3.5" />
          Inject Fault Rule
        </button>
      </div>

      <div className="rounded-xl border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900 lg:col-span-2">
        <div className="mb-3 flex items-center justify-between gap-2">
          <h2 className="text-sm font-semibold text-slate-900 dark:text-slate-100">
            Active Fault Rules ({faults.length})
          </h2>
          {faults.length > 0 && (
            <button
              type="button"
              disabled={clearAllMutation.isPending}
              onClick={() => clearAllMutation.mutate()}
              className="inline-flex items-center gap-1 rounded-md border border-slate-200 px-2.5 py-1 text-xs font-medium text-rose-600 transition hover:bg-rose-500/10 disabled:opacity-50 dark:border-slate-700 dark:text-rose-400"
            >
              <Trash2 className="h-3.5 w-3.5" />
              {clearAllMutation.isPending ? "Clearing..." : "Clear All"}
            </button>
          )}
        </div>

        {faults.length === 0 ? (
          <p className="rounded-lg border border-dashed border-slate-300 p-8 text-center text-xs text-slate-600 dark:border-slate-800 dark:text-slate-400">
            No active faults. All outbound calls to participants will proceed normally.
          </p>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="border-b border-slate-200 font-mono text-[11px] text-slate-600 dark:border-slate-800 dark:text-slate-400">
                <tr>
                  <th className="py-2 pr-3">Fault ID</th>
                  <th className="py-2 pr-3">Target</th>
                  <th className="py-2 pr-3">Type</th>
                  <th className="py-2 pr-3">Stage</th>
                  <th className="py-2 pr-3">Behavior</th>
                  <th className="py-2 pr-3">Params</th>
                  <th className="py-2 text-right">Action</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 font-mono dark:divide-slate-800">
                {faults.map((f) => (
                  <tr key={f.faultId}>
                    <td className="py-2.5 pr-3 text-slate-600 dark:text-slate-300">
                      {f.faultId}
                    </td>
                    <td className="py-2.5 pr-3 font-semibold">{f.target}</td>
                    <td className="py-2.5 pr-3">
                      <FaultBadge type={f.type} />
                    </td>
                    <td className="py-2.5 pr-3 text-slate-600 dark:text-slate-300">
                      {f.stage ?? <span className="text-slate-600 dark:text-slate-400">ALL</span>}
                    </td>
                    <td className="py-2.5 pr-3">
                      {f.behavior === "RESPONSE_LOST_AFTER_PROCESSING" ? (
                        <span className="inline-flex items-center rounded border border-rose-500/30 bg-rose-500/10 px-1.5 py-0.5 text-[10px] font-semibold text-rose-700 dark:text-rose-300">
                          RESPONSE_LOST_AFTER_PROCESSING
                        </span>
                      ) : (
                        <span className="text-slate-600 dark:text-slate-400">
                          {f.behavior ?? "BEFORE_PROCESSING"}
                        </span>
                      )}
                    </td>
                    <td className="tabular-nums py-2.5 pr-3 text-slate-600 dark:text-slate-400">
                      p={f.probability ?? 1}
                      {f.times ? `, times=${f.times}` : ""}
                      {f.delayMs !== undefined && f.delayMs !== null ? `, delay=${f.delayMs}ms` : ""}
                      {f.seed !== undefined && f.seed !== null ? `, seed=${f.seed}` : ""}
                    </td>
                    <td className="py-2.5 text-right">
                      <button
                        type="button"
                        onClick={() => f.faultId && deleteMutation.mutate(f.faultId)}
                        className="inline-flex items-center gap-1 rounded-md border border-slate-200 px-2 py-1 text-rose-500 hover:bg-rose-500/10 dark:border-slate-700"
                      >
                        <Trash2 className="h-3.5 w-3.5" />
                        Remove
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>
    </div>
  );
}
