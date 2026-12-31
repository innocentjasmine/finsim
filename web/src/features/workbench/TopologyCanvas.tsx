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
import { type RefObject, useEffect, useId, useLayoutEffect, useMemo, useRef, useState } from "react";
import type { FaultRuleDto, Institution, TransferResponse } from "@/api/types";
import type { DemoAccountView } from "@/mocks/demoEngine";
import {
  computeParticipantVisualState,
  describeTopology,
  summarizeFaultTypes,
  type StatusPillInfo,
} from "@/features/workbench/topologyPresentation";
import { cn, formatMoney } from "@/lib/utils";
import { useReducedMotion } from "@/lib/useReducedMotion";

interface BankNodeData {
  institution: Institution;
  faults: FaultRuleDto[];
  statusPills: StatusPillInfo[];
  accounts: { acc: string; account: DemoAccountView }[];
  isSource: boolean;
  isDest: boolean;
  hasFault: boolean;
  onQuickToggleTimeout: (institutionId: string) => void;
  isLeft: boolean;
  isStacked: boolean;
  [key: string]: unknown;
}

function SideHandles({ idPrefix = "" }: { idPrefix?: string }) {
  return [Position.Left, Position.Right, Position.Top, Position.Bottom].flatMap((side) => [
    <Handle key={`${side}-tgt`} type="target" position={side} id={`${idPrefix}${side}-tgt`} className="!opacity-0" />,
    <Handle key={`${side}-src`} type="source" position={side} id={`${idPrefix}${side}-src`} className="!opacity-0" />,
  ]);
}

function BankNode({ data }: NodeProps<Node<BankNodeData>>) {
  const {
    institution,
    faults,
    statusPills,
    accounts,
    isSource,
    isDest,
    hasFault,
    onQuickToggleTimeout,
    isStacked,
  } = data;
  const timeoutAction = faults.some((fault) => fault.type === "TIMEOUT")
    ? "Clear TIMEOUT"
    : "+ Inject TIMEOUT";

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
                className="inline-flex items-center gap-1 rounded border border-rose-500/30 bg-rose-500/15 px-1.5 py-0.5 font-mono text-[10px] font-semibold text-rose-800 dark:text-rose-300"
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
                  "border border-emerald-500/30 bg-emerald-500/15 text-emerald-800 dark:text-emerald-300",
                pill.variant === "warning" &&
                  "border border-amber-500/30 bg-amber-500/15 text-amber-800 dark:text-amber-300",
                pill.variant === "error" &&
                  "border border-rose-500/30 bg-rose-500/15 text-rose-800 dark:text-rose-300",
                pill.variant === "info" &&
                  "border border-sky-500/30 bg-sky-500/15 text-sky-800 dark:text-sky-300",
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
          {accounts.map(({ acc, account }) => (
            <div key={acc} className="flex items-center justify-between">
              <span className="text-slate-500 dark:text-slate-400">{acc}</span>
              <span className="font-semibold tabular-nums text-slate-900 dark:text-slate-100">
                {formatMoney(account.balance, account.currency)}
              </span>
            </div>
          ))}
        </div>
      )}

      <button
        type="button"
        onClick={() => onQuickToggleTimeout(institution.id)}
        // React Flow turns pointer events off for a node that can't be dragged or selected.
        className={cn(
          "nopan pointer-events-auto mt-2 block w-full rounded border border-dashed border-slate-200 py-1 text-center font-mono text-[10px] text-slate-500 transition motion-reduce:transition-none hover:border-slate-400 hover:text-slate-700 dark:border-slate-800 dark:text-slate-400 dark:hover:border-slate-600 dark:hover:text-slate-200",
          isStacked && "min-h-10",
        )}
        aria-label={`${timeoutAction} for ${institution.id}`}
        title={
          faults.some((fault) => fault.type === "TIMEOUT")
            ? "Click to clear TIMEOUT fault"
            : "Click to toggle TIMEOUT fault"
        }
      >
        {timeoutAction}
      </button>

      <SideHandles />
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
      <SideHandles idPrefix="hub-" />
    </div>
  );
}

// Ids of the graph only, so that no institution id can meet the switch's: a registry id has no
// colon. What an action needs is the institution in the node's data.
const HUB_NODE_ID = "hub";
const bankNodeId = (institutionId: string) => `bank:${institutionId}`;

const nodeTypes = {
  bank: BankNode,
  hub: HubNode,
};

// React Flow zooms out to 0.5 at most: in a narrower container the two columns could not be read,
// and from about 430px down not even be shown whole.
const STACKED_BELOW_PX = 480;

interface BankPlace {
  position: { x: number; y: number };
  side: string;
  hubSide: string;
  type?: "smoothstep";
}

function bankPlace(index: number, total: number, isStacked: boolean): BankPlace {
  if (!isStacked) {
    const isLeft = index % 2 === 0;
    return {
      position: { x: isLeft ? 20 : 535, y: total <= 2 ? 55 : 20 + Math.floor(index / 2) * 140 },
      side: isLeft ? "right" : "left",
      hubSide: isLeft ? "left" : "right",
    };
  }
  // One column: the first bank above the switch, the others below it.
  if (index === 0) return { position: { x: 0, y: 0 }, side: "bottom", hubSide: "top" };
  return {
    position: { x: 0, y: 110 + index * 195 },
    ...(index === 1
      ? { side: "top", hubSide: "bottom" }
      : { side: "right", hubSide: "right", type: "smoothstep" }),
  };
}

interface TopologyCanvasProps {
  participants: Institution[];
  faults: FaultRuleDto[];
  activeTransfer: TransferResponse | null;
  onQuickToggleTimeout: (institutionId: string) => void;
  demoAccounts?: Record<string, DemoAccountView>;
}

export function TopologyCanvas({
  participants,
  faults,
  activeTransfer,
  onQuickToggleTimeout,
  demoAccounts,
}: TopologyCanvasProps) {
  const reducedMotion = useReducedMotion();
  const descriptionId = useId();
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

  const containerRef = useRef<HTMLDivElement>(null);
  const size = useElementSize(containerRef);
  const isStacked = size.width > 0 && size.width < STACKED_BELOW_PX;
  const viewportChosen = useRef(false);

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
        id: HUB_NODE_ID,
        type: "hub",
        position: isStacked ? { x: 20, y: 195 } : { x: 280, y: total <= 2 ? 80 : 35 },
        draggable: false,
        data: {},
      },
    ];

    const builtEdges: Edge[] = [];

    participants.forEach((inst, index) => {
      const isLeft = index % 2 === 0;
      const { position, side, hubSide, type } = bankPlace(index, total, isStacked);

      const instFaults = faultsByTarget.get(inst.id) ?? [];
      const hasFault = instFaults.length > 0;

      // Extract accounts for this bank if provided
      const accounts: BankNodeData["accounts"] = [];
      if (demoAccounts) {
        const prefix = `${inst.id}:`;
        for (const [k, v] of Object.entries(demoAccounts)) {
          if (k.startsWith(prefix)) {
            accounts.push({ acc: k.slice(prefix.length), account: v });
          }
        }
      }

      const { isSource, isDest, debitFailed, statusPills, edgeLabel, strokeColor } =
        computeParticipantVisualState(inst.id, activeTransfer, isDark);

      builtNodes.push({
        id: bankNodeId(inst.id),
        type: "bank",
        position,
        draggable: false,
        data: {
          institution: inst,
          faults: instFaults,
          statusPills,
          accounts,
          isSource,
          isDest,
          hasFault,
          onQuickToggleTimeout,
          isLeft,
          isStacked,
        },
      });

      // Direction follows the payment legs, not array position: the debit leg runs
      // participant -> switch, the credit leg runs switch -> participant. Neutral
      // membership edges keep the participant -> switch direction.
      const creditLeg = !isSource && isDest && !debitFailed;

      builtEdges.push({
        id: `e-${inst.id}-hub`,
        type,
        source: creditLeg ? HUB_NODE_ID : bankNodeId(inst.id),
        sourceHandle: creditLeg ? `hub-${hubSide}-src` : `${side}-src`,
        target: creditLeg ? bankNodeId(inst.id) : HUB_NODE_ID,
        targetHandle: creditLeg ? `${side}-tgt` : `hub-${hubSide}-tgt`,
        ariaLabel: creditLeg
          ? `Edge from FinSim Switch to ${inst.id}`
          : `Edge from ${inst.id} to FinSim Switch`,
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
  }, [participants, faults, activeTransfer, onQuickToggleTimeout, demoAccounts, isDark, isStacked, reducedMotion]);

  // Keep React Flow's measured dimensions & handle bounds across data updates so static nodes
  // like the hub are never reset back to visibility:hidden and drop their edges (#463).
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

  const layoutKey = `${participants.map((p) => p.id).join(",")}:${Boolean(demoAccounts)}:${isStacked}`;
  const hasManyNodes = participants.length > 2;

  const height = isStacked
    ? hasManyNodes ? "h-[640px]" : "h-[540px]"
    : hasManyNodes ? "h-[380px]" : "h-[285px]";

  return (
    <div
      ref={containerRef}
      className={cn(
        "relative w-full overflow-hidden rounded-xl border border-slate-200 bg-slate-50 dark:border-slate-800 dark:bg-slate-950",
        height,
      )}
    >
      <p id={descriptionId} className="sr-only">
        {describeTopology(participants, activeTransfer)}
      </p>
      <ReactFlow
        aria-label="Network graph"
        aria-describedby={descriptionId}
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
        // Nothing happens on a box or a line; the buttons in the boxes are tab stops.
        nodesFocusable={false}
        edgesFocusable={false}
        disableKeyboardA11y
        panOnDrag={hasManyNodes}
        zoomOnScroll={hasManyNodes}
        onMove={(event) => {
          // No event: a move of the program, not of the person.
          if (event) viewportChosen.current = true;
        }}
      >
        <AutoFitView
          layoutKey={layoutKey}
          size={size}
          reducedMotion={reducedMotion}
          viewportChosen={viewportChosen}
        />
        <Background color={isDark ? "#334155" : "#cbd5e1"} gap={18} size={1} />
        <Controls
          showInteractive={false}
          onZoomIn={() => { viewportChosen.current = true; }}
          onZoomOut={() => { viewportChosen.current = true; }}
          onFitView={() => { viewportChosen.current = false; }}
        />
      </ReactFlow>
    </div>
  );
}

interface ElementSize {
  width: number;
  height: number;
}

function useElementSize(ref: RefObject<HTMLElement | null>): ElementSize {
  const [size, setSize] = useState<ElementSize>({ width: 0, height: 0 });
  useLayoutEffect(() => {
    const element = ref.current;
    if (!element) return;
    const measure = () => {
      const { clientWidth: width, clientHeight: height } = element;
      setSize((prev) => (prev.width === width && prev.height === height ? prev : { width, height }));
    };
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(element);
    return () => observer.disconnect();
  }, [ref]);
  return size;
}

interface AutoFitViewProps {
  layoutKey: string;
  size: ElementSize;
  reducedMotion: boolean;
  /** Whether the person zoomed or panned since the graph was last laid out or fitted by them. */
  viewportChosen: RefObject<boolean>;
}

function AutoFitView({ layoutKey, size, reducedMotion, viewportChosen }: AutoFitViewProps) {
  const { fitView } = useReactFlow();

  useEffect(() => {
    viewportChosen.current = false;
  }, [layoutKey, viewportChosen]);

  useEffect(() => {
    if (viewportChosen.current) return;
    const id = window.requestAnimationFrame(() => {
      void fitView({ padding: 0.18, duration: reducedMotion ? 0 : 150 });
    });
    return () => window.cancelAnimationFrame(id);
  }, [fitView, layoutKey, size, reducedMotion, viewportChosen]);

  return null;
}
