import { KeyRound, Lock } from "lucide-react";
import type { ConnectionMode } from "@/api/types";
import { cn } from "@/lib/utils";

export interface MutationError {
  message: string;
  isAuthGuard: boolean;
  /** The `key` of its `MutationAlert`: a second failure with the same text has to be announced again. */
  id: number;
}

let lastErrorId = 0;

export function mutationError(message: string, isAuthGuard: boolean): MutationError {
  lastErrorId += 1;
  return { message, isAuthGuard, id: lastErrorId };
}

interface MutationAlertProps {
  message: string | null;
  isAuthGuard?: boolean;
  mode: ConnectionMode;
  onOpenLiveAuth?: () => void;
}

export function MutationAlert({
  message,
  isAuthGuard = false,
  mode,
  onOpenLiveAuth,
}: MutationAlertProps) {
  if (!message) {
    return null;
  }

  return (
    <div
      role="alert"
      className={cn(
        "rounded-lg border p-2.5 text-[11px] leading-relaxed",
        isAuthGuard
          ? "border-amber-300/80 bg-amber-50 text-amber-900 dark:border-amber-500/30 dark:bg-amber-950/40 dark:text-amber-200"
          : "border-rose-500/30 bg-rose-500/10 font-mono text-rose-800 dark:text-rose-300",
      )}
    >
      <div className="flex items-start gap-2">
        {isAuthGuard && <Lock className="mt-0.5 h-3.5 w-3.5 shrink-0" />}
        <div className="min-w-0 flex-1 space-y-1.5">
          <p>{message}</p>
          {isAuthGuard && mode === "live" && onOpenLiveAuth && (
            <button
              type="button"
              onClick={onOpenLiveAuth}
              className="inline-flex items-center gap-1 rounded-md border border-amber-400/60 bg-white px-2 py-0.5 font-sans text-[11px] font-semibold text-amber-900 transition hover:bg-amber-100 dark:border-amber-500/40 dark:bg-amber-900/40 dark:text-amber-100 dark:hover:bg-amber-900/60"
            >
              <KeyRound className="h-3 w-3" />
              Enter Operator Token
            </button>
          )}
        </div>
      </div>
    </div>
  );
}
