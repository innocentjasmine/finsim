import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Activity,
  GitFork,
  Menu,
  Moon,
  Network as NetworkIcon,
  RotateCcw,
  ShieldAlert,
  Sun,
  Workflow,
  X,
} from "lucide-react";
import { useEffect, useLayoutEffect, useRef, useState } from "react";
import { flushSync } from "react-dom";
import { FinSimApiProvider, useFinSimApi } from "@/api/FinSimApiContext";
import {
  clearStoredOperatorToken,
  getStoredApiBaseUrl,
  getStoredOperatorToken,
  setStoredApiBaseUrl,
  setStoredOperatorToken,
} from "@/api/client";
import {
  INITIAL_READ_ONLY_GUARD_STATE,
  type ReadOnlyGuardState,
  reduceReadOnlyGuardState,
  subscribeApiAuthEvents,
} from "@/api/readOnlyGuard";
import type { ConnectionMode, TransferResponse } from "@/api/types";
import { VirtualClockWidget } from "@/components/clock/VirtualClockWidget";
import { LiveApiControl } from "@/components/live/LiveApiControl";
import { SyntheticBadge } from "@/components/shared/StateBadge";
import { ToastProvider, useToast } from "@/components/shared/Toast";
import { FaultsView } from "@/features/faults/FaultsView";
import { NetworkView } from "@/features/network/NetworkView";
import { TracesView } from "@/features/traces/TracesView";
import { WorkbenchView } from "@/features/workbench/WorkbenchView";

import { evaluateCockpitRobotsContent, syncRobotsMeta } from "@/lib/robotsMeta";
import {
  buildCockpitSearch,
  type CockpitTabId,
  parseCockpitUrlState,
} from "@/lib/urlState";
import { cn } from "@/lib/utils";
import { hasDemoChanges, resetDemoEngine } from "@/mocks/demoEngine";

const PUBLIC_SITE_URL = (
  import.meta.env.VITE_SITE_URL || "https://finsim.mhnuk2007.tech"
).replace(/\/+$/, "");

type TabId = CockpitTabId;

const NAV_ITEMS: { id: TabId; label: string; icon: typeof Workflow }[] = [
  { id: "workbench", label: "Workbench", icon: Workflow },
  { id: "traces", label: "Traces", icon: Activity },
  { id: "faults", label: "Fault Rules", icon: ShieldAlert },
  { id: "network", label: "Network", icon: NetworkIcon },
];

const DEFAULT_MODE: ConnectionMode =
  import.meta.env.VITE_DEFAULT_MODE === "live" ? "live" : "demo";

interface AppShellProps {
  tab: TabId;
  setTab: React.Dispatch<React.SetStateAction<TabId>>;
  networkId: string;
  setNetworkId: React.Dispatch<React.SetStateAction<string>>;
  onModeChange: (nextMode: ConnectionMode) => void;
  onApiBaseUrlChange: (nextUrl: string) => void;
  operatorToken: string;
  setOperatorToken: React.Dispatch<React.SetStateAction<string>>;
  guardState: ReadOnlyGuardState;
  setGuardState: React.Dispatch<React.SetStateAction<ReadOnlyGuardState>>;
  activeTransfer: TransferResponse | null;
  setActiveTransfer: React.Dispatch<React.SetStateAction<TransferResponse | null>>;
  pendingTxId: string | null;
  setPendingTxId: React.Dispatch<React.SetStateAction<string | null>>;
  scopeEpoch: number;
  setScopeEpoch: React.Dispatch<React.SetStateAction<number>>;
}

function AppShell({
  tab,
  setTab,
  networkId,
  setNetworkId,
  onModeChange,
  onApiBaseUrlChange,
  operatorToken,
  setOperatorToken,
  guardState,
  setGuardState,
  activeTransfer,
  setActiveTransfer,
  pendingTxId,
  setPendingTxId,
  scopeEpoch,
  setScopeEpoch,
}: AppShellProps) {
  const { api, mode, apiBaseUrl } = useFinSimApi();
  const queryClient = useQueryClient();
  const { showToast } = useToast();

  const [dark, setDark] = useState(() => {
    try {
      const saved = window.localStorage.getItem("finsim-theme");
      return saved ? saved === "dark" : true;
    } catch {
      return true;
    }
  });

  // Responsive sidebar state & trigger focus return
  const [sidebarOpen, setSidebarOpen] = useState(false);
  const menuTriggerRef = useRef<HTMLButtonElement | null>(null);
  const wasSidebarOpenRef = useRef(false);

  const [isUrlPopoverOpen, setIsUrlPopoverOpen] = useState(false);
  const [focusTokenOnOpen, setFocusTokenOnOpen] = useState(false);

  useEffect(() => {
    if (sidebarOpen) {
      wasSidebarOpenRef.current = true;
      const handleKeyDown = (event: KeyboardEvent) => {
        if (event.key === "Escape") setSidebarOpen(false);
      };
      document.addEventListener("keydown", handleKeyDown);
      return () => document.removeEventListener("keydown", handleKeyDown);
    }
    if (wasSidebarOpenRef.current) {
      wasSidebarOpenRef.current = false;
      menuTriggerRef.current?.focus();
    }
  }, [sidebarOpen]);

  useEffect(() => {
    document.documentElement.classList.toggle("dark", dark);
    try {
      window.localStorage.setItem("finsim-theme", dark ? "dark" : "light");
    } catch {
      // ignore storage errors
    }
  }, [dark]);

  useEffect(() => {
    if (mode !== "live") {
      setGuardState(INITIAL_READ_ONLY_GUARD_STATE);
      return;
    }
    setGuardState(INITIAL_READ_ONLY_GUARD_STATE);
    return subscribeApiAuthEvents((event) => {
      setGuardState((prev) => reduceReadOnlyGuardState(prev, event));
    });
  }, [mode, apiBaseUrl, setGuardState]);

  // Health check polling for Live API mode (every 15s)
  const healthQuery = useQuery({
    queryKey: ["health", mode, apiBaseUrl],
    queryFn: () => api.checkHealth(),
    refetchInterval: mode === "live" ? 15000 : false,
    enabled: mode === "live",
    // Offline, a check has to fail; one that waits for the connection would leave the last answer standing.
    networkMode: "always",
  });

  const networksQuery = useQuery({
    queryKey: ["networks", mode, apiBaseUrl],
    queryFn: () => api.listNetworks(),
  });

  const deepLinkedTransferQuery = useQuery({
    queryKey: ["transfer", mode, apiBaseUrl, pendingTxId],
    queryFn: () => api.getTransfer(pendingTxId!),
    enabled: Boolean(pendingTxId) && typeof api.getTransfer === "function",
    retry: false,
  });

  const isNetworkValidationPending = networksQuery.isPending;
  const networks = networksQuery.data;
  const isRequestedNetworkInvalid = Boolean(
    networks && networks.length > 0 && !networks.some((n) => n.id === networkId),
  );

  useEffect(() => {
    if (!networks || networks.length === 0) return;
    if (isRequestedNetworkInvalid) {
      setNetworkId(networks[0].id);
      setActiveTransfer(null);
      setPendingTxId(null);
      setScopeEpoch((n) => n + 1);
    }
  }, [
    networksQuery.data,
    networkId,
    setNetworkId,
    setActiveTransfer,
    setPendingTxId,
    setScopeEpoch,
  ]);

  const selectTransfer = (tx: TransferResponse) => {
    setActiveTransfer(tx);
    setPendingTxId(null);
  };

  // A link or a lookup can name a payment of another network. It opens in its own network, so that its
  // graph, its directory and Resolve never stand under a network it does not belong to.
  const openTransfer = (tx: TransferResponse) => {
    if (tx.networkId !== networkId) {
      if (networks && networks.length > 0 && !networks.some((n) => n.id === tx.networkId)) {
        setPendingTxId(null);
        showToast(
          `${tx.transactionId} belongs to network ${tx.networkId}, which is not available here.`,
          "warning",
        );
        return;
      }
      setNetworkId(tx.networkId);
      setScopeEpoch((n) => n + 1);
      showToast(`${tx.transactionId} belongs to network ${tx.networkId}. Switched to it.`, "info");
    }
    selectTransfer(tx);
  };

  const upsertTransfer = (tx: TransferResponse) => {
    selectTransfer(tx);
    queryClient.invalidateQueries({ queryKey: ["transfers"] });
  };

  // Async results reach the shell through callbacks created by the render that started the
  // request. Apply them only if mode, origin and network still match that render.
  // scopeEpoch changes on every scope-affecting action, including ones that keep mode, origin
  // and network the same (Reset, token change, switching away and back).
  const scopeKey = `${mode}\u0000${apiBaseUrl}\u0000${networkId}\u0000${scopeEpoch}`;
  const scopeKeyRef = useRef(scopeKey);
  useLayoutEffect(() => {
    scopeKeyRef.current = scopeKey;
  }, [scopeKey]);
  const isCurrentScope = () => scopeKeyRef.current === scopeKey;
  const bumpScope = () => setScopeEpoch((n) => n + 1);
  const upsertTransferInScope = (tx: TransferResponse) => {
    if (!isCurrentScope()) {
      queryClient.invalidateQueries({ queryKey: ["transfers"] });
      return;
    }
    upsertTransfer(tx);
  };
  const openTransferInScope = (tx: TransferResponse) => {
    if (isCurrentScope()) openTransfer(tx);
  };

  useEffect(() => {
    if (!pendingTxId || isNetworkValidationPending || isRequestedNetworkInvalid) return;
    if (deepLinkedTransferQuery.data) {
      openTransfer(deepLinkedTransferQuery.data);
    } else if (deepLinkedTransferQuery.isError) {
      showToast(`Could not load transfer ${pendingTxId} from URL`, "warning");
      setPendingTxId(null);
    }
  }, [
    pendingTxId,
    deepLinkedTransferQuery.data,
    deepLinkedTransferQuery.isError,
    mode,
    apiBaseUrl,
    isNetworkValidationPending,
    isRequestedNetworkInvalid,
    setActiveTransfer,
    setPendingTxId,
    showToast,
  ]);

  const handleModeChange = (nextMode: ConnectionMode) => {
    onModeChange(nextMode);
    setIsUrlPopoverOpen(false);
    setFocusTokenOnOpen(false);
    setGuardState(INITIAL_READ_ONLY_GUARD_STATE);
    setActiveTransfer(null);
    setPendingTxId(null);
    setNetworkId("sandbox");
    bumpScope();
    queryClient.clear();
    showToast(`Switched to ${nextMode === "live" ? "Live API" : "Demo"} mode`, "info");
  };

  // A reset still waiting for its task ends with the Demo view: the callback changes the shell.
  const resetTimerRef = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  useLayoutEffect(() => () => clearTimeout(resetTimerRef.current), [mode]);

  const handleResetDemo = () => {
    if (
      hasDemoChanges() &&
      !window.confirm(
        "Reset Demo? This removes its payments, fault rules and added institutions, and restores the starting balances and virtual clock.",
      )
    ) {
      return;
    }
    // A mutation reaches the Demo adapter some microtasks after its click. Resetting in a new task
    // lets a change clicked just before Reset be queued first, so that the reset drops it.
    clearTimeout(resetTimerRef.current);
    resetTimerRef.current = setTimeout(() => {
      resetDemoEngine();
      // The views must be in the new scope before a dropped change reports its error.
      flushSync(() => {
        setActiveTransfer(null);
        setPendingTxId(null);
        setNetworkId("sandbox");
        bumpScope();
      });
      queryClient.invalidateQueries();
      showToast("Demo balances, faults, and history reset", "info");
    }, 0);
  };

  const handleSaveLiveConnection = (trimmedUrl: string, trimmedToken: string) => {
    const persisted = setStoredApiBaseUrl(trimmedUrl);
    onApiBaseUrlChange(trimmedUrl);
    setStoredOperatorToken(trimmedToken);
    setOperatorToken(trimmedToken);
    setGuardState(INITIAL_READ_ONLY_GUARD_STATE);
    setIsUrlPopoverOpen(false);
    setFocusTokenOnOpen(false);
    setActiveTransfer(null);
    setPendingTxId(null);
    bumpScope();
    queryClient.invalidateQueries();
    const sessionNote =
      persisted === false ? " (this session only; browser storage unavailable)" : "";
    showToast(
      trimmedToken
        ? `Live API updated (${trimmedUrl || "default (proxy)"} · session token set)${sessionNote}`
        : `API Base URL updated: ${trimmedUrl || "default (proxy)"}${sessionNote}`,
      "info",
    );
  };

  const handleClearOperatorToken = () => {
    clearStoredOperatorToken();
    setOperatorToken("");
    setGuardState(INITIAL_READ_ONLY_GUARD_STATE);
    setActiveTransfer(null);
    setPendingTxId(null);
    bumpScope();
    queryClient.invalidateQueries();
    showToast("Cleared session operator token", "info");
  };

  const handleDisconnectLive = () => {
    clearStoredOperatorToken();
    setOperatorToken("");
    setGuardState(INITIAL_READ_ONLY_GUARD_STATE);
    setIsUrlPopoverOpen(false);
    setFocusTokenOnOpen(false);
    onModeChange("demo");
    setActiveTransfer(null);
    setPendingTxId(null);
    setNetworkId("sandbox");
    bumpScope();
    queryClient.clear();
    showToast("Disconnected Live API and cleared session token", "info");
  };

  const handleOpenLiveAuth = () => {
    setFocusTokenOnOpen(true);
    setIsUrlPopoverOpen(true);
  };

  const renderNavLinks = () => (
    <nav className="flex-1 space-y-1">
      {NAV_ITEMS.map((item) => {
        const Icon = item.icon;
        const active = tab === item.id;
        return (
          <button
            key={item.id}
            type="button"
            onClick={() => {
              setTab(item.id);
              setSidebarOpen(false);
            }}
            className={cn(
              "flex w-full items-center gap-2.5 rounded-lg px-3 py-2 text-xs font-medium transition",
              active
                ? "bg-signal-500/15 text-signal-700 dark:text-signal-300"
                : "text-slate-600 hover:bg-slate-100 dark:text-slate-400 dark:hover:bg-slate-800/70",
            )}
          >
            <Icon className="h-4 w-4" />
            {item.label}
          </button>
        );
      })}
    </nav>
  );

  return (
    <div className="flex min-h-screen bg-slate-50 text-slate-900 dark:bg-slate-950 dark:text-slate-100">
      {/* Mobile Sidebar Backdrop */}
      {sidebarOpen && (
        <div
          role="button"
          tabIndex={0}
          aria-label="Close navigation"
          onClick={() => setSidebarOpen(false)}
          onKeyDown={(e) => {
            if (e.key === "Enter" || e.key === " ") setSidebarOpen(false);
          }}
          className="fixed inset-0 z-40 bg-slate-900/60 backdrop-blur-sm md:hidden"
        />
      )}

      {/* Mobile Drawer Sidebar */}
      <aside
        id="mobile-nav-drawer"
        aria-label="Mobile navigation"
        // Closed, it is off screen, and Tab must not go there.
        inert={!sidebarOpen}
        className={cn(
          "fixed inset-y-0 left-0 z-50 flex w-64 flex-col border-r border-slate-200 bg-white p-3 shadow-2xl transition-transform duration-200 ease-in-out dark:border-slate-800 dark:bg-slate-900 md:hidden",
          sidebarOpen ? "translate-x-0" : "-translate-x-full",
        )}
      >
        <div className="mb-5 flex items-center justify-between px-2 pt-1">
          <div className="flex items-center gap-2">
            <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-signal-600 text-white dark:bg-signal-500 dark:text-slate-950">
              <GitFork className="h-4 w-4" />
            </div>
            <div>
              <div className="text-sm font-bold tracking-tight">FinSim</div>
              <div className="font-mono text-[10px] text-slate-600 dark:text-slate-400">
                Cockpit v0.1
              </div>
            </div>
          </div>
          <button
            type="button"
            onClick={() => setSidebarOpen(false)}
            className="rounded-lg p-1.5 text-slate-600 hover:bg-slate-100 hover:text-slate-900 dark:text-slate-400 dark:hover:bg-slate-800 dark:hover:text-slate-200"
            aria-label="Close menu"
            title="Close menu"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        {renderNavLinks()}
      </aside>

      {/* Desktop Persistent Sidebar */}
      <aside className="hidden w-56 shrink-0 flex-col border-r border-slate-200 bg-white p-3 dark:border-slate-800 dark:bg-slate-900/60 md:flex">
        <div className="mb-5 flex items-center gap-2 px-2 pt-1">
          <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-signal-600 text-white dark:bg-signal-500 dark:text-slate-950">
            <GitFork className="h-4 w-4" />
          </div>
          <div>
            <div className="text-sm font-bold tracking-tight">FinSim</div>
            <div className="font-mono text-[10px] text-slate-600 dark:text-slate-400">
              Cockpit v0.1
            </div>
          </div>
        </div>

        {renderNavLinks()}
      </aside>

      {/* Main Content */}
      <div className="flex min-w-0 flex-1 flex-col">
        {/* Top Bar */}
        <header className="relative flex flex-wrap items-center justify-between gap-3 border-b border-slate-200 bg-white px-5 py-3 dark:border-slate-800 dark:bg-slate-900/60">
          <div className="flex flex-wrap items-center gap-2.5">
            {/* Hamburger button on mobile */}
            <button
              ref={menuTriggerRef}
              type="button"
              onClick={() => setSidebarOpen((open) => !open)}
              aria-expanded={sidebarOpen}
              aria-controls="mobile-nav-drawer"
              aria-label="Open menu"
              className="mr-1 rounded-lg border border-slate-200 p-1.5 text-slate-600 hover:bg-slate-100 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800 md:hidden"
              title="Open menu"
            >
              <Menu className="h-4 w-4" />
            </button>

            <h1 className="text-sm font-bold tracking-tight text-slate-900 dark:text-slate-100">
              FinSim Cockpit
            </h1>

            {(networksQuery.data?.length ?? 0) > 1 ? (
              <>
                <label
                  htmlFor="active-network"
                  className="font-mono text-xs font-semibold text-slate-600 dark:text-slate-400"
                >
                  network:
                </label>
                <select
                  id="active-network"
                  name="networkId"
                  value={networkId}
                  onChange={(e) => {
                    setActiveTransfer(null);
                    setPendingTxId(null);
                    setNetworkId(e.target.value);
                    bumpScope();
                  }}
                  className="rounded-md border border-slate-200 bg-slate-100 px-2 py-0.5 font-mono text-xs font-semibold dark:border-slate-700 dark:bg-slate-800"
                >
                  {(networksQuery.data ?? []).map((n) => (
                    <option key={n.id} value={n.id}>
                      {n.id}
                    </option>
                  ))}
                </select>
              </>
            ) : (
              <>
                <span className="font-mono text-xs font-semibold text-slate-600 dark:text-slate-400">
                  network:
                </span>
                <span className="rounded-md border border-slate-200 bg-slate-100 px-2 py-0.5 font-mono text-xs font-semibold dark:border-slate-700 dark:bg-slate-800">
                  {networkId}
                </span>
              </>
            )}
            <SyntheticBadge />
            <nav aria-label="Public site links" className="flex items-center gap-3 pl-1 text-xs">
              <a
                href={`${PUBLIC_SITE_URL}/docs/`}
                className="font-medium text-slate-600 underline-offset-4 transition hover:text-slate-900 hover:underline dark:text-slate-300 dark:hover:text-white"
              >
                Docs
              </a>
              <a
                href={`${PUBLIC_SITE_URL}/`}
                className="font-medium text-slate-600 underline-offset-4 transition hover:text-slate-900 hover:underline dark:text-slate-300 dark:hover:text-white"
              >
                Home
              </a>
            </nav>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            {/* Virtual Clock Readout & Controls */}
            <VirtualClockWidget mode={mode} apiBaseUrl={apiBaseUrl} />

            {/* Dual-Mode Switcher */}
            <div
              role="group"
              aria-label="Connection mode"
              className="inline-flex rounded-lg border border-slate-200 bg-slate-100 p-0.5 text-xs dark:border-slate-700 dark:bg-slate-950"
            >
              <button
                type="button"
                aria-pressed={mode === "demo"}
                onClick={() => handleModeChange("demo")}
                className={cn(
                  "rounded-md px-2.5 py-1 font-medium transition",
                  mode === "demo"
                    ? "bg-white text-slate-900 shadow-sm dark:bg-signal-500 dark:text-slate-950"
                    : "text-slate-600 hover:text-slate-900 dark:text-slate-400 dark:hover:text-slate-200",
                )}
              >
                Demo Mode
              </button>
              <button
                type="button"
                aria-pressed={mode === "live"}
                onClick={() => handleModeChange("live")}
                className={cn(
                  "rounded-md px-2.5 py-1 font-medium transition",
                  mode === "live"
                    ? "bg-white text-slate-900 shadow-sm dark:bg-emerald-700 dark:text-white"
                    : "text-slate-600 hover:text-slate-900 dark:text-slate-400 dark:hover:text-slate-200",
                )}
              >
                Live API
              </button>
            </div>

            {/* Live Mode Health Status, Read-Only Badge & Connection Popover */}
            {mode === "live" && (
              <LiveApiControl
                apiBaseUrl={apiBaseUrl}
                operatorToken={operatorToken}
                health={healthQuery.status}
                connectionProblem={healthQuery.error?.message}
                guardState={guardState}
                isOpen={isUrlPopoverOpen}
                focusTokenOnOpen={focusTokenOnOpen}
                onOpenChange={(open) => {
                  setIsUrlPopoverOpen(open);
                  if (!open) {
                    setFocusTokenOnOpen(false);
                  }
                }}
                onSaveConnection={handleSaveLiveConnection}
                onClearToken={handleClearOperatorToken}
                onDisconnect={handleDisconnectLive}
              />
            )}

            {mode === "demo" && (
              <button
                type="button"
                onClick={handleResetDemo}
                className="inline-flex items-center gap-1 rounded-lg border border-slate-200 px-2.5 py-1.5 text-xs font-medium text-slate-600 hover:bg-slate-100 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
                title="Reset Demo balances, faults, and transfers"
              >
                <RotateCcw className="h-3.5 w-3.5" />
                Reset
              </button>
            )}

            <button
              type="button"
              onClick={() => setDark((d) => !d)}
              className="rounded-lg border border-slate-200 p-1.5 text-slate-600 hover:bg-slate-100 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
              aria-label={dark ? "Switch to light theme" : "Switch to dark theme"}
              title="Toggle theme"
            >
              {dark ? <Sun className="h-4 w-4" /> : <Moon className="h-4 w-4" />}
            </button>
          </div>
        </header>

        <main className="flex-1 p-5">
          {tab === "workbench" && (
            <WorkbenchView
              mode={mode}
              networkId={networkId}
              activeTransfer={activeTransfer}
              onTransferCreated={upsertTransferInScope}
              onOpenLiveAuth={handleOpenLiveAuth}
              scopeEpoch={scopeEpoch}
            />
          )}
          {tab === "traces" && (
            <TracesView
              mode={mode}
              networkId={networkId}
              selected={activeTransfer}
              onSelect={openTransferInScope}
              onUpdate={openTransferInScope}

              onOpenLiveAuth={handleOpenLiveAuth}
            />
          )}
          {tab === "faults" && (
            <FaultsView mode={mode} onOpenLiveAuth={handleOpenLiveAuth} />
          )}
          {tab === "network" && (
            <NetworkView
              mode={mode}
              networkId={networkId}
              onSelectNetwork={(id) => {
                setActiveTransfer(null);
                setPendingTxId(null);
                setNetworkId(id);
                bumpScope();
                showToast(`Switched active network to ${id}`, "info");
              }}
              onOpenLiveAuth={handleOpenLiveAuth}
            />
          )}
        </main>
      </div>
    </div>
  );
}

function AppContent() {
  const queryClient = useQueryClient();
  const [initialSearch] = useState(() => window.location.search);
  const initialUrlState = parseCockpitUrlState(initialSearch, DEFAULT_MODE);
  const initialBaseUrl = getStoredApiBaseUrl();

  const [tab, setTab] = useState<TabId>(initialUrlState.tab);
  const [mode, setMode] = useState<ConnectionMode>(initialUrlState.mode);
  const [networkId, setNetworkId] = useState(initialUrlState.networkId);
  const [apiBaseUrl, setApiBaseUrl] = useState(() => initialBaseUrl);
  const [operatorToken, setOperatorToken] = useState(() => getStoredOperatorToken());
  const [guardState, setGuardState] = useState<ReadOnlyGuardState>(
    INITIAL_READ_ONLY_GUARD_STATE,
  );
  const [activeTransfer, setActiveTransfer] = useState<TransferResponse | null>(null);
  const [pendingTxId, setPendingTxId] = useState<string | null>(initialUrlState.txId ?? null);
  const [scopeEpoch, setScopeEpoch] = useState(0);

  useEffect(() => {
    const nextSearch = buildCockpitSearch(
      {
        tab,
        mode,
        networkId,
        txId: activeTransfer?.transactionId ?? pendingTxId ?? null,
      },
      window.location.search,
    );
    if (nextSearch !== window.location.search) {
      window.history.replaceState(
        null,
        "",
        `${window.location.pathname}${nextSearch}${window.location.hash}`,
      );
    }
    syncRobotsMeta(evaluateCockpitRobotsContent(initialSearch, nextSearch));
  }, [initialSearch, tab, mode, networkId, activeTransfer?.transactionId, pendingTxId]);

  useEffect(() => {
    const handlePopState = () => {
      const nextState = parseCockpitUrlState(window.location.search, DEFAULT_MODE);
      setTab(nextState.tab);
      setNetworkId(nextState.networkId);
      setMode((prevMode) => {
        if (prevMode !== nextState.mode) {
          setGuardState(INITIAL_READ_ONLY_GUARD_STATE);
          queryClient.clear();
        }
        return nextState.mode;
      });
      setActiveTransfer(null);
      setPendingTxId(nextState.txId ?? null);
      setScopeEpoch((n) => n + 1);
    };
    window.addEventListener("popstate", handlePopState);
    return () => window.removeEventListener("popstate", handlePopState);
  }, [apiBaseUrl, queryClient]);

  return (
    <FinSimApiProvider mode={mode} apiBaseUrl={apiBaseUrl}>
      <AppShell
        tab={tab}
        setTab={setTab}
        networkId={networkId}
        setNetworkId={setNetworkId}
        onModeChange={setMode}
        onApiBaseUrlChange={setApiBaseUrl}
        operatorToken={operatorToken}
        setOperatorToken={setOperatorToken}
        guardState={guardState}
        setGuardState={setGuardState}
        activeTransfer={activeTransfer}
        setActiveTransfer={setActiveTransfer}
        pendingTxId={pendingTxId}
        setPendingTxId={setPendingTxId}
        scopeEpoch={scopeEpoch}
        setScopeEpoch={setScopeEpoch}
      />
    </FinSimApiProvider>
  );
}

export function App() {
  return (
    <ToastProvider>
      <AppContent />
    </ToastProvider>
  );
}
