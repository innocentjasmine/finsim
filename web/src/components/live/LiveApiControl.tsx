import {
  Check,
  ChevronDown,
  Eye,
  EyeOff,
  Globe,
  KeyRound,
  Lock,
  LogOut,
  X,
} from "lucide-react";
import { useEffect, useRef, useState } from "react";
import type { ReadOnlyGuardState } from "@/api/readOnlyGuard";
import { cn } from "@/lib/utils";

const HEALTH = {
  pending: { label: "Checking", dot: "bg-amber-500 ring-2 ring-amber-500/20" },
  success: { label: "Connected", dot: "bg-emerald-500 ring-2 ring-emerald-500/20" },
  error: { label: "Unreachable", dot: "bg-rose-500 ring-2 ring-rose-500/20" },
};

export interface LiveApiControlProps {
  apiBaseUrl: string;
  operatorToken: string;
  /** The last answer of the health check; pending until there is one. */
  health: keyof typeof HEALTH;
  connectionProblem?: string;
  guardState: ReadOnlyGuardState;
  isOpen: boolean;
  focusTokenOnOpen?: boolean;
  onOpenChange: (open: boolean) => void;
  onSaveConnection: (nextBaseUrl: string, nextToken: string) => void;
  onClearToken: () => void;
  onDisconnect: () => void;
}

export function LiveApiControl({
  apiBaseUrl,
  operatorToken,
  health,
  connectionProblem,
  guardState,
  isOpen,
  focusTokenOnOpen = false,
  onOpenChange,
  onSaveConnection,
  onClearToken,
  onDisconnect,
}: LiveApiControlProps) {
  const [tempUrlInput, setTempUrlInput] = useState(apiBaseUrl);
  const [tempTokenInput, setTempTokenInput] = useState(operatorToken);
  const [showToken, setShowToken] = useState(false);
  const [internalFocusToken, setInternalFocusToken] = useState(false);

  const popoverRef = useRef<HTMLDivElement>(null);
  const triggerRef = useRef<HTMLButtonElement>(null);
  const tokenInputRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    if (isOpen) {
      setTempUrlInput(apiBaseUrl);
      setTempTokenInput(operatorToken);
      setShowToken(false);
    } else {
      setInternalFocusToken(false);
    }
  }, [isOpen, apiBaseUrl, operatorToken]);

  useEffect(() => {
    if (isOpen && (focusTokenOnOpen || internalFocusToken)) {
      tokenInputRef.current?.focus();
      setInternalFocusToken(false);
    }
  }, [isOpen, focusTokenOnOpen, internalFocusToken]);

  useEffect(() => {
    if (!isOpen) return;

    function handleClickOutside(event: MouseEvent) {
      if (popoverRef.current && !popoverRef.current.contains(event.target as Node)) {
        onOpenChange(false);
      }
    }

    function handleKeyDown(event: KeyboardEvent) {
      if (event.key === "Escape") {
        onOpenChange(false);
        triggerRef.current?.focus();
      }
    }

    document.addEventListener("mousedown", handleClickOutside);
    document.addEventListener("keydown", handleKeyDown);
    return () => {
      document.removeEventListener("mousedown", handleClickOutside);
      document.removeEventListener("keydown", handleKeyDown);
    };
  }, [isOpen, onOpenChange]);

  const hasConfiguredToken = Boolean(operatorToken.trim());

  const handleTogglePopover = () => {
    setInternalFocusToken(false);
    onOpenChange(!isOpen);
  };

  const closeAndRestoreFocus = () => {
    onOpenChange(false);
    triggerRef.current?.focus();
  };

  const handleApply = (e: React.FormEvent) => {
    e.preventDefault();
    onSaveConnection(tempUrlInput.trim(), tempTokenInput.trim());
    triggerRef.current?.focus();
  };

  const handleClearTokenClick = () => {
    setTempTokenInput("");
    setShowToken(false);
    onClearToken();
  };

  return (
    <div className="flex items-center gap-1.5 lg:relative" ref={popoverRef}>
      {guardState.locked && (
        <button
          type="button"
          onClick={() => {
            setInternalFocusToken(true);
            onOpenChange(true);
          }}
          aria-label="Read-Only Mode active — click to enter an Operator Token in Live API settings"
          title="Guarded mutations returned 401/403. Click to enter an Operator Token."
          className="inline-flex items-center gap-1 rounded-lg border border-amber-300/80 bg-amber-50 px-2.5 py-1.5 text-[11px] font-semibold text-amber-900 transition hover:bg-amber-100 dark:border-amber-500/40 dark:bg-amber-950/40 dark:text-amber-200 dark:hover:bg-amber-950/60"
        >
          <Lock className="h-3 w-3" />
          <span>Read-Only Mode</span>
        </button>
      )}

      <button
        ref={triggerRef}
        type="button"
        aria-haspopup="dialog"
        aria-expanded={isOpen}
        aria-controls="live-api-settings-dialog"
        aria-label="Configure Live API connection and Operator Token"
        onClick={handleTogglePopover}
        className="inline-flex items-center gap-1.5 rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 text-xs font-medium text-slate-700 transition hover:bg-slate-100 dark:border-slate-700 dark:bg-slate-800/80 dark:text-slate-300 dark:hover:bg-slate-800"
        title="Configure Live API Base URL and session Operator Token"
      >
        <span className={cn("h-2 w-2 rounded-full", HEALTH[health].dot)} />
        <span className="font-mono text-[11px]">{HEALTH[health].label}</span>
        {hasConfiguredToken && (
          <span
            className={cn(
              "inline-flex items-center gap-0.5 rounded px-1.5 py-0.5 font-mono text-[10px] font-semibold",
              guardState.tokenRejected
                ? "bg-rose-500/15 text-rose-800 dark:text-rose-300"
                : "bg-emerald-500/15 text-emerald-800 dark:text-emerald-300",
            )}
          >
            <KeyRound className="h-2.5 w-2.5" />
            {guardState.tokenRejected ? "Token Rejected" : "Operator"}
          </span>
        )}
        <Globe className="ml-0.5 h-3.5 w-3.5 text-slate-400" />
        <ChevronDown className="h-3 w-3 text-slate-400" />
      </button>

      {isOpen && (
        <form
          id="live-api-settings-dialog"
          role="dialog"
          aria-label="Live API Connection Settings"
          onSubmit={handleApply}
          // Below lg the panel is placed in the page header, which spans the viewport; the trigger may not.
          className="absolute inset-x-4 top-full z-50 ml-auto mt-1.5 max-w-96 rounded-xl border border-slate-200 bg-white p-3.5 shadow-xl dark:border-slate-800 dark:bg-slate-900 lg:left-auto lg:right-0 lg:w-96"
        >
          <div className="mb-2.5 flex items-center justify-between">
            <span className="text-xs font-semibold text-slate-900 dark:text-slate-100">
              Live API Connection
            </span>
            <button
              type="button"
              aria-label="Close Live API settings"
              onClick={closeAndRestoreFocus}
              className="rounded p-0.5 text-slate-400 hover:text-slate-600 dark:hover:text-slate-200"
            >
              <X className="h-3.5 w-3.5" />
            </button>
          </div>

          {connectionProblem && (
            <p
              role="alert"
              className="mb-3 break-words rounded-lg border border-rose-200 bg-rose-50 px-2.5 py-2 text-[11px] leading-relaxed text-rose-800 dark:border-rose-500/30 dark:bg-rose-950/40 dark:text-rose-200"
            >
              {connectionProblem}
            </p>
          )}

          {guardState.locked && (
            <div
              role="status"
              className="mb-3 rounded-lg border border-amber-200 bg-amber-50 px-2.5 py-2 text-[11px] text-amber-900 dark:border-amber-500/30 dark:bg-amber-950/40 dark:text-amber-200"
            >
              <div className="flex items-center gap-1.5 font-semibold">
                <Lock className="h-3.5 w-3.5 shrink-0" />
                <span>
                  {guardState.tokenRejected
                    ? "Operator token rejected"
                    : "Read-Only Mode active"}
                </span>
              </div>
              <p className="mt-1 leading-relaxed">
                {guardState.tokenRejected
                  ? `Server returned ${guardState.status ?? 403}${guardState.code ? ` (${guardState.code})` : ""}. Paste a valid FINSIM_ADMIN_TOKEN or clear the token.`
                  : `Guarded mutations returned ${guardState.status ?? 403}${guardState.code ? ` (${guardState.code})` : ""}. Read-only inspection works without auth; enter an Operator Token below to unlock mutations.`}
              </p>
            </div>
          )}

          <div className="space-y-3">
            <div>
              <label
                htmlFor="live-api-base-url"
                className="mb-1 block text-[11px] font-medium text-slate-700 dark:text-slate-300"
              >
                Live API Base URL
              </label>
              <input
                id="live-api-base-url"
                name="apiBaseUrl"
                aria-label="Live API Base URL"
                type="text"
                placeholder="e.g. http://localhost:8080"
                value={tempUrlInput}
                onChange={(e) => setTempUrlInput(e.target.value)}
                className="w-full rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 font-mono text-xs dark:border-slate-700 dark:bg-slate-950"
              />

              <div className="mt-1.5 flex flex-wrap gap-1.5">
                <button
                  type="button"
                  onClick={() => setTempUrlInput("http://localhost:8080")}
                  className="rounded border border-slate-200 bg-slate-100 px-2 py-0.5 font-mono text-[10px] text-slate-600 hover:bg-slate-200 dark:border-slate-700 dark:bg-slate-800 dark:text-slate-300"
                >
                  localhost:8080
                </button>
                <button
                  type="button"
                  onClick={() => setTempUrlInput("")}
                  className="rounded border border-slate-200 bg-slate-100 px-2 py-0.5 font-mono text-[10px] text-slate-600 hover:bg-slate-200 dark:border-slate-700 dark:bg-slate-800 dark:text-slate-300"
                >
                  default (proxy)
                </button>
              </div>
            </div>

            <div className="border-t border-slate-100 pt-2.5 dark:border-slate-800">
              <div className="mb-1 flex items-center justify-between gap-2">
                <label
                  htmlFor="live-api-operator-token"
                  className="flex items-center gap-1 text-[11px] font-medium text-slate-700 dark:text-slate-300"
                >
                  <KeyRound className="h-3 w-3 text-slate-400" />
                  Operator Token (session-only)
                </label>
                {(tempTokenInput || hasConfiguredToken) && (
                  <button
                    type="button"
                    onClick={handleClearTokenClick}
                    className="font-mono text-[10px] font-medium text-rose-600 hover:underline dark:text-rose-400"
                  >
                    Clear
                  </button>
                )}
              </div>

              <div className="flex gap-1.5">
                <input
                  ref={tokenInputRef}
                  id="live-api-operator-token"
                  name="operatorToken"
                  aria-label="Operator Token"
                  type={showToken ? "text" : "password"}
                  autoComplete="off"
                  spellCheck={false}
                  placeholder="Optional FINSIM_ADMIN_TOKEN..."
                  value={tempTokenInput}
                  onChange={(e) => setTempTokenInput(e.target.value)}
                  className="min-w-0 flex-1 rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 font-mono text-xs dark:border-slate-700 dark:bg-slate-950"
                />
                <button
                  type="button"
                  aria-label={showToken ? "Hide operator token" : "Show operator token"}
                  onClick={() => setShowToken((prev) => !prev)}
                  className="rounded-lg border border-slate-200 bg-slate-50 px-2 text-slate-500 hover:bg-slate-100 hover:text-slate-700 dark:border-slate-700 dark:bg-slate-800 dark:text-slate-400 dark:hover:text-slate-200"
                  title={showToken ? "Hide token" : "Show token"}
                >
                  {showToken ? <EyeOff className="h-3.5 w-3.5" /> : <Eye className="h-3.5 w-3.5" />}
                </button>
              </div>
              <p className="mt-1 text-[10px] leading-snug text-slate-500 dark:text-slate-400">
                Sent as <code className="font-mono">Authorization: Bearer</code> in Live mode. Kept
                in session memory / <code className="font-mono">sessionStorage</code> only (never{" "}
                <code className="font-mono">localStorage</code> or URL).
              </p>
            </div>
          </div>

          <div className="mt-3 flex items-center justify-between gap-2 border-t border-slate-100 pt-2.5 dark:border-slate-800">
            <button
              type="button"
              onClick={onDisconnect}
              className="inline-flex items-center gap-1 rounded-md px-2 py-1 text-xs font-medium text-rose-800 hover:bg-rose-500/10 dark:text-rose-400"
              title="Switch to Demo Mode and clear session Operator Token"
            >
              <LogOut className="h-3 w-3" />
              Disconnect
            </button>

            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={closeAndRestoreFocus}
                className="rounded-md px-2.5 py-1 text-xs text-slate-600 hover:bg-slate-100 dark:text-slate-400 dark:hover:bg-slate-800"
              >
                Cancel
              </button>
              <button
                type="submit"
                className="inline-flex items-center gap-1 rounded-md bg-signal-600 px-3 py-1 text-xs font-semibold text-white hover:bg-signal-700 dark:bg-signal-500 dark:text-slate-950 dark:hover:bg-signal-400"
              >
                <Check className="h-3 w-3" />
                Apply
              </button>
            </div>
          </div>
        </form>
      )}
    </div>
  );
}
