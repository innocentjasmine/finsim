import { Play } from "lucide-react";
import { useEffect, useRef } from "react";
import type { FaultRuleDto } from "@/api/types";
import { FaultBadge } from "@/components/shared/StateBadge";
import {
  describeRule,
  PRESET_FROM,
  PRESET_TO,
  rulesInTheWay,
  type WorkbenchPreset,
} from "@/features/workbench/presets";

interface PresetPreviewProps {
  id: string;
  preset: WorkbenchPreset;
  faults: FaultRuleDto[];
  busy: boolean;
  onRun: () => void;
  onCancel: () => void;
}

const account = (at: typeof PRESET_FROM) => `${at.institutionId}:${at.accountReference}`;

/** What a preset is about to change, before it changes it. */
export function PresetPreview({ id, preset, faults, busy, onRun, onCancel }: PresetPreviewProps) {
  const { rule } = preset;
  const inTheWay = rulesInTheWay(faults);
  // The section, not Run Preset: a held Enter key would start the preset at once.
  const sectionRef = useRef<HTMLElement>(null);
  useEffect(() => sectionRef.current?.focus(), []);
  return (
    <section
      ref={sectionRef}
      id={id}
      tabIndex={-1}
      aria-label={`Preview: ${preset.label}`}
      onKeyDown={(e) => {
        if (e.key === "Escape") onCancel();
      }}
      className="space-y-2 rounded-lg border border-slate-200 bg-white p-3 text-xs text-slate-700 dark:border-slate-800 dark:bg-slate-900 dark:text-slate-300"
    >
      <p className="font-semibold text-slate-900 dark:text-slate-100">{preset.label}</p>
      <ol className="list-decimal space-y-1 pl-5">
        {rule && (
          <li>
            Adds one fault rule for one call to <span className="font-mono">{rule.target}</span>:{" "}
            <FaultBadge type={rule.type} stage={rule.stage} behavior={rule.behavior} />
          </li>
        )}
        <li>
          Sends USD {preset.amount} from <span className="font-mono">{account(PRESET_FROM)}</span> to{" "}
          <span className="font-mono">{account(PRESET_TO)}</span>.
        </li>
        {rule && <li>Removes that rule again if the transfer did not use it up.</li>}
      </ol>
      {inTheWay.length > 0 ? (
        <p role="status" className="text-amber-800 dark:text-amber-300">
          Cannot run while other rules act on these banks: {inTheWay.map(describeRule).join(", ")}.
          Remove them in Fault Rules, or wait until they are used up.
        </p>
      ) : (
        <p>Other fault rules stay as they are.</p>
      )}
      <div className="flex gap-2">
        <button
          type="button"
          disabled={busy || inTheWay.length > 0}
          onClick={onRun}
          className="inline-flex items-center gap-1.5 rounded-lg bg-signal-600 px-3 py-1.5 font-semibold text-white transition hover:bg-signal-700 disabled:opacity-50 dark:bg-signal-500 dark:text-slate-950 dark:hover:bg-signal-400"
        >
          <Play className="h-3.5 w-3.5" />
          Run Preset
        </button>
        <button
          type="button"
          onClick={onCancel}
          className="rounded-lg border border-slate-300 px-3 py-1.5 font-semibold transition hover:bg-slate-50 dark:border-slate-700 dark:hover:bg-slate-800"
        >
          Cancel
        </button>
      </div>
    </section>
  );
}
