import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Check,
  CheckCircle2,
  ChevronDown,
  Clock,
  Copy,
  HelpCircle,
  Play,
  RefreshCw,
  Repeat,
  ShieldAlert,
  Terminal,
} from "lucide-react";
import { useEffect, useLayoutEffect, useRef, useState } from "react";
import { useFinSimApi } from "@/api/FinSimApiContext";
import { getStoredOperatorToken } from "@/api/client";
import { formatMutationError, isOperatorGuardError } from "@/api/readOnlyGuard";
import type {
  ConnectionMode,
  CreateTransferRequest,
  TransferResponse,
} from "@/api/types";
import { MutationAlert } from "@/components/shared/MutationAlert";
import { FaultBadge } from "@/components/shared/StateBadge";
import { useToast } from "@/components/shared/Toast";
import { TraceWaterfall } from "@/features/traces/TraceWaterfall";
import { TopologyCanvas } from "@/features/workbench/TopologyCanvas";
import { findTimeoutFaultForTarget } from "@/features/workbench/topologyPresentation";
import {
  buildTransferCliCommand,
  formatMoney,
  generateIdempotencyKey,
} from "@/lib/utils";
import { mutationNetworkMode } from "@/lib/mutationNetworkMode";
import { getDemoBalances } from "@/mocks/demoEngine";

interface WorkbenchViewProps {
  mode: ConnectionMode;
  networkId: string;
  activeTransfer: TransferResponse | null;
  onTransferCreated: (tx: TransferResponse) => void;
  onOpenLiveAuth?: () => void;
  scopeEpoch?: number;
}

export function WorkbenchView({
  mode: propMode,
  networkId,
  activeTransfer,
  onTransferCreated,
  onOpenLiveAuth,
  scopeEpoch = 0,
}: WorkbenchViewProps) {
  const { api, mode, apiBaseUrl } = useFinSimApi(propMode);
  const queryClient = useQueryClient();
  const { showToast } = useToast();

  const [fromInst, setFromInst] = useState("bank-a");
  const [fromAcc, setFromAcc] = useState("ACC-1");
  const [toInst, setToInst] = useState("bank-b");
  const [toAcc, setToAcc] = useState("ACC-2");
  const [amount, setAmount] = useState("100.00");
  const [currency, setCurrency] = useState("USD");
  const [reference, setReference] = useState("DEMO-001");
  const [idempotencyKey, setIdempotencyKey] = useState(() => generateIdempotencyKey("tx"));
  const [sentKeys, setSentKeys] = useState<Set<string>>(() => new Set());
  const [lastSubmitted, setLastSubmitted] = useState<{
    networkId: string;
    mode: ConnectionMode;
    apiBaseUrl: string;
    idempotencyKey: string;
    body: CreateTransferRequest;
    transactionId?: string;
  } | null>(null);
  const [hasUnresolvedSubmission, setHasUnresolvedSubmission] = useState(false);
  const [copiedCli, setCopiedCli] = useState(false);
  const cliTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const [errorState, setErrorState] = useState<{ message: string; isAuthGuard: boolean } | null>(
    null,
  );
  const [showGuide, setShowGuide] = useState(false);

  // Monotonic scope version incremented on any mode, origin, network, or parent scopeEpoch change.
  // Captured at mutation/preset initiation so late callbacks cannot leak across scopes even when
  // TanStack Query refreshes onSuccess/onError closures on rerender.
  const viewScope = `${mode}\u0000${apiBaseUrl}\u0000${networkId}\u0000${scopeEpoch}`;
  const viewScopeRef = useRef(viewScope);
  const scopeVersionRef = useRef(0);
  useLayoutEffect(() => {
    if (viewScopeRef.current !== viewScope) {
      viewScopeRef.current = viewScope;
      scopeVersionRef.current += 1;
    }
  }, [viewScope]);
  useLayoutEffect(() => {
    return () => {
      scopeVersionRef.current += 1;
    };
  }, []);
  const captureScope = () => {
    const version = scopeVersionRef.current;
    return () => scopeVersionRef.current === version;
  };

  useEffect(() => {
    setSentKeys(new Set());
    setLastSubmitted(null);
    setHasUnresolvedSubmission(false);
    setErrorState(null);
  }, [mode, apiBaseUrl, networkId, scopeEpoch]);

  useEffect(() => {
    return () => {
      if (cliTimerRef.current !== null) {
        clearTimeout(cliTimerRef.current);
      }
    };
  }, []);

  const markKeySent = (key: string) => {
    setSentKeys((prev) => {
      if (prev.has(key)) return prev;
      const next = new Set(prev);
      next.add(key);
      return next;
    });
  };

  const handleCopyCli = async () => {
    const cmd = buildTransferCliCommand({
      networkId,
      fromInst,
      fromAcc,
      toInst,
      toAcc,
      amount,
      currency,
      reference,
      idempotencyKey,
      apiBaseUrl: mode === "live" ? apiBaseUrl : "",
    });
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(cmd);
    }
    setCopiedCli(true);
    if (cliTimerRef.current !== null) {
      clearTimeout(cliTimerRef.current);
    }
    cliTimerRef.current = setTimeout(() => {
      cliTimerRef.current = null;
      setCopiedCli(false);
    }, 1600);
    showToast("Copied finsim transfer command to clipboard", "info");
  };

  const handleMutationError = (err: unknown, fallback: string) => {
    const isAuthGuard = isOperatorGuardError(err);
    const msg = formatMutationError(err, fallback, Boolean(getStoredOperatorToken()));
    setErrorState({ message: msg, isAuthGuard });
    showToast(msg, isAuthGuard ? "warning" : "error");
  };

  const directoryQuery = useQuery({
    queryKey: ["directory", mode, apiBaseUrl, networkId],
    queryFn: () => api.getNetworkDirectory(networkId),
  });

  const faultsQuery = useQuery({
    queryKey: ["faults", mode, apiBaseUrl],
    queryFn: () => api.listFaults(),
  });

  const traceQuery = useQuery({
    queryKey: [
      "trace",
      mode,
      apiBaseUrl,
      activeTransfer?.transactionId,
      activeTransfer?.state,
    ],
    queryFn: () => api.getTrace(activeTransfer!.transactionId),
    enabled: Boolean(activeTransfer?.transactionId),
  });

  const refreshAll = () => {
    queryClient.invalidateQueries({ queryKey: ["faults", mode, apiBaseUrl] });
    queryClient.invalidateQueries({ queryKey: ["trace", mode, apiBaseUrl] });
  };

  const clearAllFaults = async (faultsQueryKey: readonly [string, ConnectionMode, string]) => {
    const current = faultsQuery.data ?? [];
    if (current.length > 0) {
      await api.clearFaults();
      queryClient.invalidateQueries({ queryKey: faultsQueryKey });
    }
  };

  const submitTransferWithMeta = async (
    targetNetworkId: string,
    usedKey: string,
    body: CreateTransferRequest,
  ): Promise<{ transfer: TransferResponse; status: number; replayed: boolean }> => {
    if (typeof api.createTransferWithMeta === "function") {
      return api.createTransferWithMeta(targetNetworkId, usedKey, body);
    }
    const transfer = await api.createTransfer(targetNetworkId, usedKey, body);
    return { transfer, status: 201, replayed: false };
  };

  const transferMutation = useMutation({
    networkMode: mutationNetworkMode(mode),
    onMutate: (vars: { idempotencyKey: string; body: CreateTransferRequest }) => {
      // Capture original submitted request immediately so a lost response can still be retried
      // with the exact same key and payload instead of generating a new transfer.
      setLastSubmitted({
        networkId,
        mode,
        apiBaseUrl,
        idempotencyKey: vars.idempotencyKey,
        body: vars.body,
      });
      return { isSameScope: captureScope() };
    },
    mutationFn: (vars: { idempotencyKey: string; body: CreateTransferRequest }) =>
      submitTransferWithMeta(networkId, vars.idempotencyKey, vars.body),
    onSuccess: (result, vars, context) => {
      const tx = result.transfer;
      if (!context?.isSameScope()) {
        queryClient.invalidateQueries({ queryKey: ["transfers"] });
        return;
      }
      markKeySent(vars.idempotencyKey);
      setLastSubmitted({
        networkId,
        mode,
        apiBaseUrl,
        idempotencyKey: vars.idempotencyKey,
        body: vars.body,
        transactionId: tx.transactionId,
      });
      setHasUnresolvedSubmission(false);
      setErrorState(null);
      onTransferCreated(tx);
      refreshAll();
      if (result.replayed) {
        showToast(
          `Replay ${result.status} OK: returned existing transfer ${tx.transactionId} (${tx.state})`,
          "info",
        );
      } else if (tx.state === "COMPLETED") {
        showToast(
          `Transfer ${tx.transactionId} completed (${formatMoney(tx.money.amount, tx.money.currency)})`,
          "success",
        );
      } else if (tx.state === "UNKNOWN") {
        showToast(
          `Transfer ${tx.transactionId} entered UNKNOWN state (reconciliation required)`,
          "warning",
        );
      } else {
        showToast(`Transfer ${tx.transactionId} state: ${tx.state}`, "info");
      }
    },
    onError: (err, _vars, context) => {
      if (!context?.isSameScope()) return;
      setHasUnresolvedSubmission(true);
      handleMutationError(err, "Transfer failed");
    },
  });

  const replayMutation = useMutation({
    networkMode: mutationNetworkMode(mode),
    onMutate: () => ({ isSameScope: captureScope() }),
    mutationFn: () => {
      if (mode !== "demo") {
        return Promise.reject(
          new Error(
            "Replay is disabled in Live mode because an external simulation reset cannot be detected client-side.",
          ),
        );
      }
      if (
        !lastSubmitted ||
        lastSubmitted.mode !== mode ||
        lastSubmitted.apiBaseUrl !== apiBaseUrl ||
        lastSubmitted.networkId !== networkId
      ) {
        return Promise.reject(
          new Error("No prior transfer in this scope to replay. Send a transfer first."),
        );
      }
      return submitTransferWithMeta(
        lastSubmitted.networkId,
        lastSubmitted.idempotencyKey,
        lastSubmitted.body,
      );
    },
    onSuccess: (result, _vars, context) => {
      const tx = result.transfer;
      if (!context?.isSameScope()) {
        queryClient.invalidateQueries({ queryKey: ["transfers"] });
        return;
      }
      setLastSubmitted((prev) =>
        prev ? { ...prev, transactionId: tx.transactionId } : prev,
      );
      if (lastSubmitted) {
        markKeySent(lastSubmitted.idempotencyKey);
      }
      setHasUnresolvedSubmission(false);
      setErrorState(null);
      onTransferCreated(tx);
      refreshAll();
      if (result.replayed) {
        showToast(
          `Replay ${result.status} OK: returned existing transfer ${tx.transactionId} (${tx.state})`,
          "info",
        );
      } else {
        showToast(
          `Created ${result.status}: transfer ${tx.transactionId} (${tx.state})`,
          tx.state === "COMPLETED" ? "success" : tx.state === "UNKNOWN" ? "warning" : "info",
        );
      }
    },
    onError: (err, _vars, context) => {
      if (!context?.isSameScope()) return;
      setHasUnresolvedSubmission(true);
      handleMutationError(err, "Replay failed");
    },
  });

  const conflictMutation = useMutation({
    networkMode: mutationNetworkMode(mode),
    onMutate: () => ({ isSameScope: captureScope() }),
    mutationFn: (usedKey: string) => {
      const conflictReference = reference.endsWith("-CONFLICT")
        ? `${reference.slice(0, 130)}-ALT`
        : reference.length > 131
          ? `${reference.slice(0, 131)}-CONFLICT`
          : `${reference}-CONFLICT`;
      return api.createTransfer(networkId, usedKey, {
        from: { institutionId: fromInst, accountReference: fromAcc },
        to: { institutionId: toInst, accountReference: toAcc },
        money: { amount, currency },
        reference: conflictReference,
      });
    },
    onSuccess: (tx, usedKey, context) => {
      if (!context?.isSameScope()) {
        queryClient.invalidateQueries({ queryKey: ["transfers"] });
        return;
      }
      markKeySent(usedKey);
      setErrorState(null);
      onTransferCreated(tx);
      refreshAll();
      showToast(
        `Returned ${tx.state} for ${tx.transactionId} (key was not recorded on server)`,
        "info",
      );
    },
    onError: (err, _usedKey, context) => {
      if (!context?.isSameScope()) return;
      handleMutationError(err, "Idempotency conflict test failed");
    },
  });

  const resolveMutation = useMutation({
    networkMode: mutationNetworkMode(mode),
    onMutate: () => ({ isSameScope: captureScope() }),
    mutationFn: (txId: string) => api.resolveTransfer(txId),
    onSuccess: (tx, _txId, context) => {
      if (!context?.isSameScope()) {
        queryClient.invalidateQueries({ queryKey: ["transfers"] });
        return;
      }
      setErrorState(null);
      onTransferCreated(tx);
      refreshAll();
      showToast(`Transfer ${tx.transactionId} resolved (${tx.state})`, "success");
    },
    onError: (err, _txId, context) => {
      if (!context?.isSameScope()) return;
      handleMutationError(err, "Resolve failed");
    },
  });

  const quickToggleTimeout = async (institutionId: string) => {
    const isSameScope = captureScope();
    const faultsQueryKey = ["faults", mode, apiBaseUrl] as const;
    setErrorState(null);
    const existing = findTimeoutFaultForTarget(faultsQuery.data ?? [], institutionId);
    try {
      if (existing?.faultId) {
        await api.deleteFault(existing.faultId);
        queryClient.invalidateQueries({ queryKey: faultsQueryKey });
        if (!isSameScope()) return;
        showToast(`Cleared fault on ${institutionId}`, "info");
      } else {
        await api.addFault({
          target: institutionId,
          type: "TIMEOUT",
          times: 1,
          probability: 1.0,
        });
        queryClient.invalidateQueries({ queryKey: faultsQueryKey });
        if (!isSameScope()) return;
        showToast(`Injected 1x TIMEOUT fault on ${institutionId}`, "warning");
      }
    } catch (err) {
      if (!isSameScope()) return;
      handleMutationError(err, "Failed to update fault rule");
    }
  };

  const runHappyPathPreset = async () => {
    const isSameScope = captureScope();
    const faultsQueryKey = ["faults", mode, apiBaseUrl] as const;
    setErrorState(null);
    try {
      await clearAllFaults(faultsQueryKey);
      if (!isSameScope()) return;
      setFromInst("bank-a");
      setFromAcc("ACC-1");
      setToInst("bank-b");
      setToAcc("ACC-2");
      setAmount("100.00");
      setCurrency("USD");
      setReference("HAPPY-PATH");
      const freshKey = generateIdempotencyKey("happy");
      setIdempotencyKey(freshKey);

      const tx = await api.createTransfer(networkId, freshKey, {
        from: { institutionId: "bank-a", accountReference: "ACC-1" },
        to: { institutionId: "bank-b", accountReference: "ACC-2" },
        money: { amount: "100.00", currency: "USD" },
        reference: "HAPPY-PATH",
      });
      if (!isSameScope()) {
        queryClient.invalidateQueries({ queryKey: ["transfers"] });
        return;
      }
      markKeySent(freshKey);
      onTransferCreated(tx);
      refreshAll();
      showToast(`Transfer ${tx.transactionId} completed ($100.00)`, "success");
    } catch (err) {
      if (!isSameScope()) return;
      handleMutationError(err, "Preset failed");
    }
  };

  const runTimeoutPreset = async () => {
    const isSameScope = captureScope();
    const faultsQueryKey = ["faults", mode, apiBaseUrl] as const;
    setErrorState(null);
    try {
      await clearAllFaults(faultsQueryKey);
      if (!isSameScope()) return;
      await api.addFault({
        target: "bank-b",
        type: "TIMEOUT",
        times: 1,
        probability: 1.0,
      });
      queryClient.invalidateQueries({ queryKey: faultsQueryKey });
      if (!isSameScope()) return;

      setFromInst("bank-a");
      setFromAcc("ACC-1");
      setToInst("bank-b");
      setToAcc("ACC-2");
      setAmount("50.00");
      setCurrency("USD");
      setReference("TIMEOUT-DEMO");
      const freshKey = generateIdempotencyKey("chaos");
      setIdempotencyKey(freshKey);

      const tx = await api.createTransfer(networkId, freshKey, {
        from: { institutionId: "bank-a", accountReference: "ACC-1" },
        to: { institutionId: "bank-b", accountReference: "ACC-2" },
        money: { amount: "50.00", currency: "USD" },
        reference: "TIMEOUT-DEMO",
      });
      if (!isSameScope()) {
        queryClient.invalidateQueries({ queryKey: ["transfers"] });
        return;
      }
      markKeySent(freshKey);
      onTransferCreated(tx);
      refreshAll();
      if (tx.state === "UNKNOWN") {
        showToast(
          `Transfer ${tx.transactionId} hit UNKNOWN state (reconciliation required)`,
          "warning",
        );
      } else {
        showToast(`Transfer ${tx.transactionId} finished with state ${tx.state}`, "info");
      }
    } catch (err) {
      if (!isSameScope()) return;
      handleMutationError(err, "Scenario failed");
    }
  };

  const runDuplicateDeliveryPreset = async () => {
    const isSameScope = captureScope();
    const faultsQueryKey = ["faults", mode, apiBaseUrl] as const;
    setErrorState(null);
    try {
      await clearAllFaults(faultsQueryKey);
      if (!isSameScope()) return;
      await api.addFault({
        target: "bank-b",
        type: "DUPLICATE_DELIVERY",
        times: 1,
        probability: 1.0,
      });
      queryClient.invalidateQueries({ queryKey: faultsQueryKey });
      if (!isSameScope()) return;

      setFromInst("bank-a");
      setFromAcc("ACC-1");
      setToInst("bank-b");
      setToAcc("ACC-2");
      setAmount("25.00");
      setCurrency("USD");
      setReference("DUP-DELIVERY");
      const freshKey = generateIdempotencyKey("dup");
      setIdempotencyKey(freshKey);

      const tx = await api.createTransfer(networkId, freshKey, {
        from: { institutionId: "bank-a", accountReference: "ACC-1" },
        to: { institutionId: "bank-b", accountReference: "ACC-2" },
        money: { amount: "25.00", currency: "USD" },
        reference: "DUP-DELIVERY",
      });
      if (!isSameScope()) {
        queryClient.invalidateQueries({ queryKey: ["transfers"] });
        return;
      }
      markKeySent(freshKey);
      onTransferCreated(tx);
      refreshAll();
      showToast(
        `Transfer ${tx.transactionId} completed ($25.00) with duplicate delivery verified`,
        "success",
      );
    } catch (err) {
      if (!isSameScope()) return;
      handleMutationError(err, "Scenario failed");
    }
  };

  const runLostAckAfterProcessingPreset = async () => {
    const isSameScope = captureScope();
    const faultsQueryKey = ["faults", mode, apiBaseUrl] as const;
    setErrorState(null);
    try {
      await clearAllFaults(faultsQueryKey);
      if (!isSameScope()) return;
      await api.addFault({
        target: "bank-b",
        type: "TIMEOUT",
        stage: "CREDIT",
        behavior: "RESPONSE_LOST_AFTER_PROCESSING",
        times: 1,
        probability: 1.0,
      });
      queryClient.invalidateQueries({ queryKey: faultsQueryKey });
      if (!isSameScope()) return;

      setFromInst("bank-a");
      setFromAcc("ACC-1");
      setToInst("bank-b");
      setToAcc("ACC-2");
      setAmount("50.00");
      setCurrency("USD");
      setReference("LOST-ACK-DEMO");
      const freshKey = generateIdempotencyKey("lostack");
      setIdempotencyKey(freshKey);

      const tx = await api.createTransfer(networkId, freshKey, {
        from: { institutionId: "bank-a", accountReference: "ACC-1" },
        to: { institutionId: "bank-b", accountReference: "ACC-2" },
        money: { amount: "50.00", currency: "USD" },
        reference: "LOST-ACK-DEMO",
      });
      if (!isSameScope()) {
        queryClient.invalidateQueries({ queryKey: ["transfers"] });
        return;
      }
      markKeySent(freshKey);
      onTransferCreated(tx);
      refreshAll();
      if (tx.state === "UNKNOWN") {
        showToast(
          `Transfer ${tx.transactionId} entered UNKNOWN after lost CREDIT ACK — click Resolve Transfer to confirm without double-crediting`,
          "warning",
        );
      } else {
        showToast(`Transfer ${tx.transactionId} finished with state ${tx.state}`, "info");
      }
    } catch (err) {
      if (!isSameScope()) return;
      handleMutationError(err, "Scenario failed");
    }
  };

  const participants = directoryQuery.data?.participants ?? [];
  const faults = faultsQuery.data ?? [];
  const demoBalances = mode === "demo" ? getDemoBalances() : null;

  return (
    <div className="space-y-4">
      {/* Top Row: Topology + Guided Chaos Presets */}
      <div className="grid gap-4 lg:grid-cols-3">
        <div className="space-y-2 lg:col-span-2">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div>
              <h2 className="text-sm font-semibold text-slate-900 dark:text-slate-100">
                Network Topology — <span className="font-mono">{networkId}</span>
              </h2>
              <p className="text-xs text-slate-600 dark:text-slate-400">
                Click bank to toggle TIMEOUT or pick a chaos preset:
              </p>
            </div>
            <div className="flex flex-wrap items-center gap-1.5">
              <button
                type="button"
                onClick={runHappyPathPreset}
                className="inline-flex items-center gap-1.5 rounded-lg border border-emerald-500/30 bg-emerald-500/10 px-2.5 py-1.5 text-xs font-semibold text-emerald-700 transition hover:bg-emerald-500/20 dark:text-emerald-300"
                title="Clears active faults & sends $100.00 bank-a -> bank-b"
              >
                <CheckCircle2 className="h-3.5 w-3.5 text-emerald-600 dark:text-emerald-400" />
                Happy Path ($100)
              </button>
              <button
                type="button"
                onClick={runTimeoutPreset}
                className="inline-flex items-center gap-1.5 rounded-lg border border-amber-500/30 bg-amber-500/10 px-2.5 py-1.5 text-xs font-semibold text-amber-700 transition hover:bg-amber-500/20 dark:text-amber-300"
                title="Injects 1x TIMEOUT on bank-b & sends $50.00 -> UNKNOWN"
              >
                <Clock className="h-3.5 w-3.5 text-amber-600 dark:text-amber-400" />
                Timeout → UNKNOWN ($50)
              </button>
              <button
                type="button"
                onClick={runDuplicateDeliveryPreset}
                className="inline-flex items-center gap-1.5 rounded-lg border border-violet-500/30 bg-violet-500/10 px-2.5 py-1.5 text-xs font-semibold text-violet-700 transition hover:bg-violet-500/20 dark:text-violet-300"
                title="Injects 1x DUPLICATE_DELIVERY on bank-b & sends $25.00"
              >
                <Copy className="h-3.5 w-3.5 text-violet-600 dark:text-violet-400" />
                Duplicate Delivery ($25)
              </button>
              <button
                type="button"
                onClick={runLostAckAfterProcessingPreset}
                className="inline-flex items-center gap-1.5 rounded-lg border border-rose-500/30 bg-rose-500/10 px-2.5 py-1.5 text-xs font-semibold text-rose-700 transition hover:bg-rose-500/20 dark:text-rose-300"
                title="Injects stage=CREDIT TIMEOUT (RESPONSE_LOST_AFTER_PROCESSING) on bank-b & sends $50.00 -> UNKNOWN"
              >
                <ShieldAlert className="h-3.5 w-3.5 text-rose-600 dark:text-rose-400" />
                Lost Ack After Processing ($50)
              </button>
            </div>
          </div>

          <TopologyCanvas
            participants={participants}
            faults={faults}
            activeTransfer={activeTransfer}
            onQuickToggleTimeout={quickToggleTimeout}
            balances={demoBalances ?? undefined}
            currency={activeTransfer?.money.currency ?? currency ?? "USD"}
          />

          {demoBalances && (
            <div className="flex flex-wrap items-center gap-3 rounded-lg border border-slate-200 bg-white px-3 py-2 text-xs dark:border-slate-800 dark:bg-slate-900">
              <span className="font-semibold text-slate-600 dark:text-slate-400">Demo Balances:</span>
              {Object.entries(demoBalances).map(([acc, bal]) => (
                <span key={acc} className="tabular-nums font-mono text-slate-700 dark:text-slate-300">
                  {acc}: <strong>{formatMoney(bal.toFixed(2), activeTransfer?.money.currency ?? "USD")}</strong>
                </span>
              ))}
            </div>
          )}
        </div>

        {/* Transfer Runner */}
        <div className="flex flex-col justify-between rounded-xl border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
          <div className="space-y-3">
            <div className="flex items-center justify-between gap-2">
              <h2 className="text-sm font-semibold text-slate-900 dark:text-slate-100">
                Execute Transfer
              </h2>
              <button
                type="button"
                onClick={handleCopyCli}
                className="inline-flex items-center gap-1 rounded-md border border-slate-200 bg-slate-50 px-2 py-1 text-[11px] font-medium text-slate-600 transition hover:bg-slate-100 dark:border-slate-700 dark:bg-slate-800 dark:text-slate-300 dark:hover:bg-slate-700"
                title="Copy finsim transfer CLI command"
              >
                {copiedCli ? (
                  <Check className="h-3 w-3 text-emerald-600 dark:text-emerald-400" />
                ) : (
                  <Terminal className="h-3 w-3" />
                )}
                {copiedCli ? "Copied" : "Copy CLI"}
              </button>
            </div>

            <div className="grid grid-cols-2 gap-2">
              <label htmlFor="tx-from-inst" className="space-y-1 text-xs">
                <span className="text-slate-600 dark:text-slate-400">From Institution</span>
                <select
                  id="tx-from-inst"
                  name="fromInstitutionId"
                  value={fromInst}
                  onChange={(e) => setFromInst(e.target.value)}
                  className="w-full rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 font-mono text-xs dark:border-slate-700 dark:bg-slate-950"
                >
                  {(participants.length ? participants : [{ id: "bank-a" }, { id: "bank-b" }]).map(
                    (p) => (
                      <option key={p.id} value={p.id}>
                        {p.id}
                      </option>
                    ),
                  )}
                </select>
              </label>
              <label htmlFor="tx-from-acc" className="space-y-1 text-xs">
                <span className="text-slate-600 dark:text-slate-400">From Account</span>
                <input
                  id="tx-from-acc"
                  name="fromAccountReference"
                  value={fromAcc}
                  onChange={(e) => setFromAcc(e.target.value)}
                  className="w-full rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 font-mono text-xs dark:border-slate-700 dark:bg-slate-950"
                />
              </label>
            </div>

            <div className="grid grid-cols-2 gap-2">
              <label htmlFor="tx-to-inst" className="space-y-1 text-xs">
                <span className="text-slate-600 dark:text-slate-400">To Institution</span>
                <select
                  id="tx-to-inst"
                  name="toInstitutionId"
                  value={toInst}
                  onChange={(e) => setToInst(e.target.value)}
                  className="w-full rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 font-mono text-xs dark:border-slate-700 dark:bg-slate-950"
                >
                  {(participants.length ? participants : [{ id: "bank-a" }, { id: "bank-b" }]).map(
                    (p) => (
                      <option key={p.id} value={p.id}>
                        {p.id}
                      </option>
                    ),
                  )}
                </select>
              </label>
              <label htmlFor="tx-to-acc" className="space-y-1 text-xs">
                <span className="text-slate-600 dark:text-slate-400">To Account</span>
                <input
                  id="tx-to-acc"
                  name="toAccountReference"
                  value={toAcc}
                  onChange={(e) => setToAcc(e.target.value)}
                  className="w-full rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 font-mono text-xs dark:border-slate-700 dark:bg-slate-950"
                />
              </label>
            </div>

            <div className="grid grid-cols-3 gap-2">
              <label htmlFor="tx-amount" className="col-span-2 space-y-1 text-xs">
                <span className="text-slate-600 dark:text-slate-400">Amount</span>
                <input
                  id="tx-amount"
                  name="amount"
                  value={amount}
                  onChange={(e) => setAmount(e.target.value)}
                  className="tabular-nums w-full rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 font-mono text-xs dark:border-slate-700 dark:bg-slate-950"
                />
              </label>
              <label htmlFor="tx-currency" className="space-y-1 text-xs">
                <span className="text-slate-600 dark:text-slate-400">Currency</span>
                <input
                  id="tx-currency"
                  name="currency"
                  value={currency}
                  onChange={(e) => setCurrency(e.target.value.toUpperCase())}
                  className="w-full rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 font-mono text-xs dark:border-slate-700 dark:bg-slate-950"
                />
              </label>
            </div>

            <div className="grid grid-cols-2 gap-2">
              <label htmlFor="tx-reference" className="space-y-1 text-xs">
                <span className="text-slate-600 dark:text-slate-400">Reference</span>
                <input
                  id="tx-reference"
                  name="reference"
                  value={reference}
                  onChange={(e) => setReference(e.target.value)}
                  className="w-full rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 font-mono text-xs dark:border-slate-700 dark:bg-slate-950"
                />
              </label>
              <div className="space-y-1 text-xs">
                <div className="flex items-center justify-between text-slate-600 dark:text-slate-400">
                  <label htmlFor="tx-idempotency-key">Idempotency-Key</label>
                  <button
                    type="button"
                    onClick={() => setIdempotencyKey(generateIdempotencyKey("tx"))}
                    className="text-signal-600 hover:text-signal-500 dark:text-signal-400 dark:hover:text-signal-300"
                    title="Generate new key"
                    aria-label="Generate new idempotency key"
                  >
                    <RefreshCw className="h-3 w-3" />
                  </button>
                </div>
                <input
                  id="tx-idempotency-key"
                  name="idempotencyKey"
                  value={idempotencyKey}
                  onChange={(e) => setIdempotencyKey(e.target.value)}
                  className="w-full rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 font-mono text-xs dark:border-slate-700 dark:bg-slate-950"
                />
              </div>
            </div>

            {faults.length > 0 && (
              <div className="flex flex-wrap items-center gap-1.5 rounded-lg bg-rose-500/10 px-2.5 py-1.5 text-[11px] text-rose-600 dark:text-rose-300">
                <ShieldAlert className="h-3.5 w-3.5" />
                <span>Active faults:</span>
                {faults.map((f) => (
                  <span key={f.faultId} className="inline-flex items-center gap-1">
                    <span className="font-mono">{f.target}</span>
                    <FaultBadge type={f.type} stage={f.stage} behavior={f.behavior} />
                  </span>
                ))}
              </div>
            )}

            {errorState && (
              <MutationAlert
                message={errorState.message}
                isAuthGuard={errorState.isAuthGuard}
                mode={mode}
                onOpenLiveAuth={onOpenLiveAuth}
              />
            )}
          </div>

          <div className="mt-3 flex flex-wrap items-center gap-2">
            <button
              type="button"
              disabled={
                transferMutation.isPending ||
                replayMutation.isPending ||
                conflictMutation.isPending
              }
              onClick={() =>
                transferMutation.mutate({
                  idempotencyKey,
                  body: {
                    from: { institutionId: fromInst, accountReference: fromAcc },
                    to: { institutionId: toInst, accountReference: toAcc },
                    money: { amount, currency },
                    reference,
                  },
                })
              }
              className="inline-flex flex-1 items-center justify-center gap-1.5 rounded-lg bg-signal-600 px-3 py-2 text-xs font-semibold text-white transition hover:bg-signal-500 dark:bg-signal-500 dark:text-slate-950 dark:hover:bg-signal-400 disabled:opacity-50"
            >
              <Play className="h-3.5 w-3.5" />
              {transferMutation.isPending ? "Orchestrating..." : "Send Transfer"}
            </button>
            <button
              type="button"
              disabled={
                mode !== "demo" ||
                !lastSubmitted ||
                lastSubmitted.mode !== mode ||
                lastSubmitted.apiBaseUrl !== apiBaseUrl ||
                lastSubmitted.networkId !== networkId ||
                transferMutation.isPending ||
                replayMutation.isPending ||
                conflictMutation.isPending
              }
              onClick={() => replayMutation.mutate()}
              className="inline-flex items-center justify-center gap-1.5 rounded-lg border border-slate-300 bg-white px-3 py-2 text-xs font-semibold text-slate-700 transition hover:bg-slate-50 dark:border-slate-700 dark:bg-slate-800 dark:text-slate-200 dark:hover:bg-slate-700 disabled:opacity-50"
              title={
                mode !== "demo"
                  ? "Replay is disabled in Live mode where run continuity cannot be guaranteed across external resets"
                  : lastSubmitted
                    ? `Re-submit original request (${lastSubmitted.idempotencyKey}${lastSubmitted.transactionId ? `, ${lastSubmitted.transactionId}` : ""})`
                    : "Send a transfer first to replay its original request"
              }
            >
              <Repeat className="h-3.5 w-3.5 text-slate-500 dark:text-slate-400" />
              Replay original request
            </button>
            <button
              type="button"
              disabled={
                !sentKeys.has(idempotencyKey) ||
                transferMutation.isPending ||
                replayMutation.isPending ||
                conflictMutation.isPending
              }
              onClick={() => conflictMutation.mutate(idempotencyKey)}
              className="inline-flex items-center justify-center gap-1.5 rounded-lg border border-amber-500/40 bg-amber-500/10 px-3 py-2 text-xs font-semibold text-amber-700 transition hover:bg-amber-500/20 dark:text-amber-300 disabled:opacity-50"
              title={
                sentKeys.has(idempotencyKey)
                  ? "Re-submit active Idempotency-Key with modified reference to trigger 409 IDEMPOTENCY_CONFLICT"
                  : "Send a transfer with the active Idempotency-Key first to test 409 conflict"
              }
            >
              <ShieldAlert className="h-3.5 w-3.5" />
              {conflictMutation.isPending ? "Testing 409..." : "Test 409 Conflict"}
            </button>
          </div>
        </div>
      </div>

      {/* Bottom Row: Active Transfer Trace Waterfall */}
      {hasUnresolvedSubmission && lastSubmitted ? (
        <div
          role="status"
          className="rounded-xl border border-amber-500/40 bg-amber-500/10 p-5 text-sm text-amber-800 dark:text-amber-200"
        >
          <p className="font-semibold">
            Latest submission outcome unconfirmed (no trusted transaction ID received)
          </p>
          <p className="mt-1 text-xs leading-relaxed">
            Captured key <span className="font-mono">{lastSubmitted.idempotencyKey}</span>. Resolve
            is hidden so an unrelated previously selected transfer cannot be targeted.
            {mode === "demo"
              ? " Use Replay original request above to recover the outcome."
              : " Inspect Traces or History to verify this key before retrying."}
          </p>
        </div>
      ) : activeTransfer ? (
        <TraceWaterfall
          mode={mode}
          transfer={activeTransfer}
          trace={traceQuery.data}
          onResolve={(id) => resolveMutation.mutate(id)}
          resolving={resolveMutation.isPending}
        />
      ) : (
        <div className="space-y-3 rounded-xl border border-dashed border-slate-300 p-6 text-center dark:border-slate-800">
          <p className="text-sm font-medium text-slate-700 dark:text-slate-300">
            Send a transfer or select a preset above (e.g.{" "}
            <span className="font-semibold text-amber-600 dark:text-amber-400">
              Timeout → UNKNOWN
            </span>
            ) to observe execution traces and ADR 0001 forward-recovery.
          </p>

          <div>
            <button
              type="button"
              onClick={() => setShowGuide((v) => !v)}
              className="inline-flex items-center gap-1.5 rounded-md border border-slate-200 px-2.5 py-1 text-xs font-medium text-slate-600 transition hover:bg-slate-100 dark:border-slate-800 dark:text-slate-400 dark:hover:bg-slate-800/70"
            >
              <HelpCircle className="h-3.5 w-3.5 text-signal-600 dark:text-signal-400" />
              What is FinSim? How ADR 0001 works
              <ChevronDown
                className={`h-3.5 w-3.5 transition-transform ${showGuide ? "rotate-180" : ""}`}
              />
            </button>
          </div>

          {showGuide && (
            <div className="mx-auto max-w-3xl rounded-lg border border-slate-200 bg-white p-4 text-left text-xs text-slate-600 dark:border-slate-800 dark:bg-slate-900/70 dark:text-slate-300">
              <div className="grid gap-3 sm:grid-cols-3">
                <div>
                  <div className="font-semibold text-slate-900 dark:text-slate-100">
                    1. Safe Synthetic Network
                  </div>
                  <p className="mt-1 text-[11px] leading-relaxed text-slate-500 dark:text-slate-400">
                    FinSim simulates two-leg bank transfers (debit source → credit destination)
                    between synthetic banks using <span className="font-mono">wf.transfer.v1</span>.
                  </p>
                </div>
                <div>
                  <div className="font-semibold text-slate-900 dark:text-slate-100">
                    2. Timeout ≠ Failed (UNKNOWN)
                  </div>
                  <p className="mt-1 text-[11px] leading-relaxed text-slate-500 dark:text-slate-400">
                    When a bank times out, FinSim enters <span className="font-mono">UNKNOWN</span>{" "}
                    and blocks blind retries (<span className="font-mono">409</span>) so money is
                    never double-spent.
                  </p>
                </div>
                <div>
                  <div className="font-semibold text-slate-900 dark:text-slate-100">
                    3. Ground-Truth Resolution
                  </div>
                  <p className="mt-1 text-[11px] leading-relaxed text-slate-500 dark:text-slate-400">
                    Clicking <strong>Resolve Transfer</strong> queries participant status endpoints
                    to forward-recover (<span className="font-mono">COMPLETED</span>) or safely
                    reverse/reject.
                  </p>
                </div>
              </div>
            </div>
          )}
        </div>
      )}
    </div>
  );
}
