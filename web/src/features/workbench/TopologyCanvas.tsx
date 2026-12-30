import {
  Background,
  Controls,
  type Edge,
  Handle,
  MarkerType,
  type Node,
  type NodeProps,
  Position,
  ReactFlow,
  useNodesState,
  useReactFlow,
} from "@xyflow/react";
import "@xyflow/react/dist/style.css";
import { Building2, ShieldAlert, Workflow } from "lucide-react";
import { useEffect, useMemo, useState } from "react";
import type { FaultRuleDto, Institution, TransferResponse } from "@/api/types";
import {
  computeParticipantVisualState,
  summarizeFaultTypes,
  type StatusPillInfo,
} from "@/features/workbench/topologyPresentation";
import { cn, formatMoney } from "@/lib/utils";
import { useReducedMotion } from "@/lib/useReducedMotion";

interface BankNodeData {
  institution: Institution;
  faults: FaultRuleDto[];
  statusPills: StatusPillInfo[];
  accounts: { acc: string; bal: number }[];
  currency: string;
  isSource: boolean;
  isDest: boolean;
  hasFault: boolean;
  onQuickToggleTimeout: (institutionId: string) => void;
  isLeft: boolean;
  [key: string]: unknown;
}

function BankNode({ data }: NodeProps<Node<BankNodeData>>) {
  const {
    institution,
    faults,
    statusPills,
    accounts,
    currency,
    isSource,
    isDest,
    hasFault,
    onQuickToggleTimeout,
  } = data;

  return (
    <div
      className={cn(
        "relative w-[215px] rounded-xl border bg-white p-3 text-slate-900 shadow-sm transition motion-reduce:transition-none dark:bg-slate-900 dark:text-slate-100",
        hasFault
          ? "border-rose-500 shadow-rose-500/10 ring-1 ring-rose-500"
          : isSource || isDest
            ? "border-emerald-500 shadow-emerald-500/10 ring-1 ring-emerald-500"
            : "border-slate-200 dark:border-slate-800",
      )}
    >
      <div className="flex flex-wrap items-center justify-between gap-1.5">
        <span className="flex items-center gap-1.5 font-mono text-xs font-semibold text-slate-900 dark:text-slate-100">
          <Building2 className="h-3.5 w-3.5 text-slate-400 dark:text-slate-500" />
          {institution.id}
        </span>
        <div className="flex flex-wrap items-center justify-end gap-1">
          {hasFault &&
            summarizeFaultTypes(faults).map(({ type, count }) => (
              <span
                key={type}
                title={`${count} ${type} fault${count === 1 ? "" : "s"}`}
                className="inline-flex items-center gap-1 rounded border border-rose-500/30 bg-rose-500/15 px-1.5 py-0.5 font-mono text-[10px] font-semibold text-rose-700 dark:text-rose-300"
              >
                <ShieldAlert className="h-3 w-3" />
                {type}
                {count > 1 ? ` ×${count}` : ""}
              </span>
            ))}
          {statusPills.map((pill) => (
            <span
              key={pill.text}
              className={cn(
                "inline-flex items-center rounded px-1.5 py-0.5 font-mono text-[10px] font-semibold",
                pill.variant === "success" &&
                  "border border-emerald-500/30 bg-emerald-500/15 text-emerald-700 dark:text-emerald-300",
                pill.variant === "warning" &&
                  "border border-amber-500/30 bg-amber-500/15 text-amber-700 dark:text-amber-300",
                pill.variant === "error" &&
                  "border border-rose-500/30 bg-rose-500/15 text-rose-700 dark:text-rose-300",
                pill.variant === "info" &&
                  "border border-sky-500/30 bg-sky-500/15 text-sky-700 dark:text-sky-300",
              )}
            >
              {pill.text}
            </span>
          ))}
        </div>
      </div>

      <div className="mt-0.5 truncate text-[11px] text-slate-500 dark:text-slate-400">
        {institution.name}
      </div>

      {accounts.length > 0 && (
        <div className="mt-2 space-y-1 rounded-md border border-slate-200/80 bg-slate-50/90 p-1.5 font-mono text-[10px] dark:border-slate-800 dark:bg-slate-950/80">
          {accounts.map(({ acc, bal }) => (
            <div key={acc} className="flex items-center justify-between">
              <span className="text-slate-500 dark:text-slate-400">{acc}</span>
              <span className="font-semibold tabular-nums text-slate-900 dark:text-slate-100">
                {formatMoney(bal.toFixed(2), currency)}
              </span>
            </div>
          ))}
        </div>
      )}

      <button
        type="button"
        onClick={() => onQuickToggleTimeout(institution.id)}
        className="mt-2 block w-full rounded border border-dashed border-slate-200 py-1 text-center font-mono text-[10px] text-slate-500 transition motion-reduce:transition-none hover:border-slate-400 hover:text-slate-700 dark:border-slate-800 dark:text-slate-400 dark:hover:border-slate-600 dark:hover:text-slate-200"
        title={
          faults.some((fault) => fault.type === "TIMEOUT")
            ? "Click to clear TIMEOUT fault"
            : "Click to toggle TIMEOUT fault"
        }
      >
        {faults.some((fault) => fault.type === "TIMEOUT")
          ? "Clear TIMEOUT"
          : "+ Inject TIMEOUT"}
      </button>

      {/* Connection handles */}
      <Handle type="target" position={Position.Left} id="left-tgt" className="!opacity-0" />
      <Handle type="source" position={Position.Left} id="left-src" className="!opacity-0" />
      <Handle type="target" position={Position.Right} id="right-tgt" className="!opacity-0" />
      <Handle type="source" position={Position.Right} id="right-src" className="!opacity-0" />
    </div>
  );
}

function HubNode() {
  return (
    <div className="relative flex w-[175px] flex-col items-center justify-center gap-1 rounded-xl border border-signal-500/60 bg-white px-3 py-3 text-center shadow-sm dark:bg-slate-900">
      <div className="flex items-center gap-1.5 text-signal-600 dark:text-signal-400">
        <Workflow className="h-4 w-4" />
        <span className="font-mono text-xs font-semibold">FinSim Switch</span>
      </div>
      <span className="font-mono text-[10px] text-slate-500 dark:text-slate-400">
        wf.transfer.v1
      </span>
      <Handle type="target" position={Position.Left} id="hub-left-tgt" className="!opacity-0" />
      <Handle type="source" position={Position.Left} id="hub-left-src" className="!opacity-0" />
      <Handle type="target" position={Position.Right} id="hub-right-tgt" className="!opacity-0" />
      <Handle type="source" position={Position.Right} id="hub-right-src" className="!opacity-0" />
    </div>
  );
}

const nodeTypes = {
  bank: BankNode,
  hub: HubNode,
};

interface TopologyCanvasProps {
  participants: Institution[];
  faults: FaultRuleDto[];
  activeTransfer: TransferResponse | null;
  onQuickToggleTimeout: (institutionId: string) => void;
  balances?: Record<string, number>;
  currency?: string;
}

export function TopologyCanvas({
  participants,
  faults,
  activeTransfer,
  onQuickToggleTimeout,
  balances,
  currency = "USD",
}: TopologyCanvasProps) {
  const reducedMotion = useReducedMotion();
  const [isDark, setIsDark] = useState(() =>
    typeof document !== "undefined"
      ? document.documentElement.classList.contains("dark")
      : true,
  );

  useEffect(() => {
    const updateTheme = () => {
      setIsDark(document.documentElement.classList.contains("dark"));
    };
    updateTheme();
    const observer = new MutationObserver(updateTheme);
    observer.observe(document.documentElement, {
      attributes: true,
      attributeFilter: ["class"],
    });
    return () => observer.disconnect();
  }, []);

  const { nodes: computedNodes, edges } = useMemo(() => {
    const faultsByTarget = new Map<string, FaultRuleDto[]>();
    for (const f of faults) {
      const list = faultsByTarget.get(f.target) ?? [];
      list.push(f);
      faultsByTarget.set(f.target, list);
    }

    const total = participants.length;
    const isSettled =
      activeTransfer?.state === "COMPLETED" || activeTransfer?.state === "REJECTED";
    const builtNodes: Node[] = [
      {
        id: "finsim-hub",
        type: "hub",
        position: { x: 280, y: total <= 2 ? 80 : 35 },
        draggable: false,
        data: {},
      },
    ];

    const builtEdges: Edge[] = [];

    participants.forEach((inst, index) => {
      const isLeft = index % 2 === 0;
      const row = Math.floor(index / 2);
      const x = isLeft ? 20 : 535;
      const y = total <= 2 ? 55 : 20 + row * 140;

      const instFaults = faultsByTarget.get(inst.id) ?? [];
      const hasFault = instFaults.length > 0;

      // Extract accounts for this bank if balances provided
      const accounts: { acc: string; bal: number }[] = [];
      if (balances) {
        const prefix = `${inst.id}:`;
        for (const [k, v] of Object.entries(balances)) {
          if (k.startsWith(prefix)) {
            accounts.push({ acc: k.slice(prefix.length), bal: v });
          }
        }
      }

      const { isSource, isDest, debitFailed, statusPills, edgeLabel, strokeColor } =
        computeParticipantVisualState(inst.id, activeTransfer, isDark);

      builtNodes.push({
        id: inst.id,
        type: "bank",
        position: { x, y },
        draggable: false,
        data: {
          institution: inst,
          faults: instFaults,
          statusPills,
          accounts,
          currency,
          isSource,
          isDest,
          hasFault,
          onQuickToggleTimeout,
          isLeft,
        },
      });

      // Direction follows the payment legs, not array position: the debit leg runs
      // participant -> switch, the credit leg runs switch -> participant. Neutral
      // membership edges keep the participant -> switch direction.
      const participantSide = isLeft ? "right" : "left";
      const hubSide = isLeft ? "left" : "right";
      const creditLeg = !isSource && isDest && !debitFailed;

      builtEdges.push({
        id: `e-${inst.id}-hub`,
        source: creditLeg ? "finsim-hub" : inst.id,
        sourceHandle: creditLeg ? `hub-${hubSide}-src` : `${participantSide}-src`,
        target: creditLeg ? inst.id : "finsim-hub",
        targetHandle: creditLeg ? `${participantSide}-tgt` : `hub-${hubSide}-tgt`,
        animated: !reducedMotion && Boolean((isSource || (isDest && !debitFailed)) && !isSettled),
        label: edgeLabel,
        labelStyle: {
          fill: isDark ? "#ff8559" : "#c6410d",
          fontSize: 10,
          fontFamily: "JetBrains Mono",
          fontWeight: 700,
        },
        labelBgStyle: {
          fill: isDark ? "#101916" : "#fff4ef",
          fillOpacity: 0.95,
          stroke: isDark ? "#e04f16" : "#ffc6ae",
          strokeWidth: 1,
        },
        labelBgPadding: [4, 2],
        labelBgBorderRadius: 4,
        style: { stroke: strokeColor, strokeWidth: isSource || isDest ? 2.5 : 1.5 },
        markerEnd: {
          type: MarkerType.ArrowClosed,
          color: strokeColor,
        },
      });
    });

    return { nodes: builtNodes, edges: builtEdges };
  }, [participants, faults, activeTransfer, onQuickToggleTimeout, balances, currency, isDark, reducedMotion]);

  // Keep React Flow's measured dimensions & handle bounds across data updates so static nodes
  // like finsim-hub are never reset back to visibility:hidden and drop their edges (#463).
  const [nodes, setNodes, onNodesChange] = useNodesState(computedNodes);
  useEffect(() => {
    setNodes((prev) => {
      const prevById = new Map(prev.map((node) => [node.id, node]));
      return computedNodes.map((next) => {
        const existing = prevById.get(next.id);
        return existing?.measured ? { ...next, measured: existing.measured } : next;
      });
    });
  }, [computedNodes, setNodes]);

  const layoutKey = `${participants.map((p) => p.id).join(",")}:${Boolean(balances)}`;
  const hasManyNodes = participants.length > 2;

  return (
    <div
      className={cn(
        "w-full overflow-hidden rounded-xl border border-slate-200 bg-slate-50 dark:border-slate-800 dark:bg-slate-950",
        hasManyNodes ? "h-[380px]" : "h-[285px]",
      )}
    >
      <ReactFlow
        nodes={nodes}
        edges={edges}
        onNodesChange={onNodesChange}
        nodeTypes={nodeTypes}
        colorMode={isDark ? "dark" : "light"}
        fitView
        fitViewOptions={{ padding: 0.18 }}
        nodesDraggable={false}
        nodesConnectable={false}
        elementsSelectable={false}
        panOnDrag={hasManyNodes}
        zoomOnScroll={hasManyNodes}
      >
        <AutoFitView layoutKey={layoutKey} reducedMotion={reducedMotion} />
        <Background color={isDark ? "#334155" : "#cbd5e1"} gap={18} size={1} />
        <Controls showInteractive={false} />
      </ReactFlow>
    </div>
  );
}

function AutoFitView({ layoutKey, reducedMotion }: { layoutKey: string; reducedMotion: boolean }) {
  const { fitView } = useReactFlow();

  useEffect(() => {
    if (reducedMotion) {
      void fitView({ padding: 0.18, duration: 0 });
      return;
    }
    const id = window.requestAnimationFrame(() => {
      fitView({ padding: 0.18, duration: 150 });
    });
    return () => window.cancelAnimationFrame(id);
  }, [fitView, layoutKey, reducedMotion]);

  return null;
}
