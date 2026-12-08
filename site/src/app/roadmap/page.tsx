import type { Metadata } from "next";
import { createPageMetadata } from "@/lib/metadata";
import { REPO_BLOB, REPO_ISSUES, REPO_PULLS } from "@/lib/site-config";

export const metadata: Metadata = createPageMetadata({
  title: "Roadmap",
  description:
    "Transparent breakdown of shipped Milestone 1 features, active Milestone 2 design and ledger work, and planned Milestone 3 capabilities across FinSim.",
  path: "/roadmap",
});

const AVAILABLE_M1 = [
  "Versioned finsim/v1 HTTP/JSON participant contract (contract/finsim-v1.openapi.yaml)",
  "Four sample banks: Java 21 (Spring Boot), Python (FastAPI), Node.js/TypeScript (Fastify), and Go (net/http)",
  "Transfer orchestration, idempotency, and UNKNOWN reconciliation (ADR 0001)",
  "Deterministic fault injection (DELAY, TIMEOUT, DUPLICATE_DELIVERY, RESPONSE_LOST_AFTER_PROCESSING) with seeded PRNG",
  "Declarative Scenario DSL (finsim/scenario/v1) and --verify-replay",
  "Execution traces (GET /api/v1/transfers/{id}/trace) and Trace Waterfall",
  "Dynamic network directory discovery (GET /api/v1/networks/{id}/directory)",
  "CLI suite and 8-phase finsim verify --url conformance runner",
  "Docker Compose quickstart and OCI/Caddy deployment stack",
  "Vite + React 19 Simulation Cockpit (web/) with zero-backend Demo Mode",
];

const AVAILABLE_M2 = [
  {
    label: "ATM participant (atm-01), cassette simulation, and partial-dispense reconciliation",
    href: `${REPO_PULLS}/251`,
    refText: "#33 / #251",
    extra: { label: "ADR 0002 accepted (#178)", href: `${REPO_BLOB}/docs/adr/0002-atm-participant-and-partial-dispense.md` },
  },
  {
    label: "DiscreteVirtualClock engine, scenario ADVANCE_TIME, and Two-Clocks TraceEvent.virtualAt",
    href: `${REPO_PULLS}/185`,
    refText: "#185 / #235",
    extra: { label: "Virtual Clock architecture", href: `${REPO_BLOB}/docs/architecture/virtual-clock.md` },
  },
  {
    label: "Virtual clock HTTP API (/api/v1/clock), Cockpit VirtualClockWidget header bar (#264), and shared prod guard",
    href: `${REPO_PULLS}/264`,
    refText: "#173 / #256 / #264",
    extra: { label: "ADR 0003 (#186)", href: `${REPO_BLOB}/docs/adr/0003-virtual-clock-api-and-control-guard.md` },
  },
  {
    label: "Immutable double-entry ledger, V9 immutability rules, hold reservations, and run-scoped projections",
    href: `${REPO_PULLS}/258`,
    refText: "#28 / #258",
    extra: { label: "Ledger architecture", href: `${REPO_BLOB}/docs/architecture/ledger.md` },
  },
  {
    label: "Custom network creation API (POST /api/v1/networks) and CLI (finsim networks create)",
    href: `${REPO_PULLS}/252`,
    refText: "#205 / #252",
    extra: { label: "Registry guide", href: `${REPO_BLOB}/docs/registry.md` },
  },
  {
    label: "Institution status lifecycle (ACTIVE/SUSPENDED), member removal, and prod admin guard",
    href: `${REPO_PULLS}/271`,
    refText: "#194 / #271",
    extra: { label: "ADR 0007", href: `${REPO_BLOB}/docs/adr/0007-registry-lifecycle-api.md` },
  },
];

const IN_REVIEW_M2 = [
  {
    label: "Simulation state snapshot, reset, and fixture restore engine",
    href: `${REPO_ISSUES}/32`,
    refText: "#32",
    extra: { label: "ADR 0005 in PR #255", href: `${REPO_PULLS}/255` },
  },
];

const PLANNED_M2 = [
  { label: "Read-only Double-Entry Ledger HTTP APIs (/api/v1/ledger/*, unblocked by #258)", href: `${REPO_ISSUES}/172`, refText: "#172" },
  { label: "Paginated transfer history (GET /api/v1/transfers)", href: `${REPO_ISSUES}/170`, refText: "#170" },
  { label: "Optional ACCOUNT_INQUIRY participant capability", href: `${REPO_ISSUES}/171`, refText: "#171" },
  { label: "Interactive Cockpit ATM cassette & partial-dispense simulator (Live API unblocked by #251)", href: `${REPO_ISSUES}/179`, refText: "#179" },
  { label: "Cockpit NetworkView controls for network creation, status, and member removal (unblocked by #271)", href: `${REPO_ISSUES}/212`, refText: "#212" },
  { label: "Card authorization, capture, void, expiry, and refund model (unblocked on ledger holds & clock by #258/#256)", href: `${REPO_ISSUES}/204`, refText: "#204" },
  { label: "Hosted production fault-injection guard & optional operator bearer-token hardening", href: `${REPO_ISSUES}/177`, refText: "#177" },
];

export default function RoadmapPage() {
  return (
    <main className="pt-[68px]">
      <section className="py-16 border-b border-[var(--border)]">
        <div className="w-full max-w-[1200px] mx-auto px-6">
          <h1 className="text-[clamp(2.25rem,4vw,3.5rem)] font-bold tracking-[-0.035em] leading-[1.06] max-w-[20ch]">
            Shipped today vs. in review and planned.
          </h1>
          <p className="mt-5 text-base text-[var(--muted)] max-w-[62ch]">
            FinSim only claims what runs on <code className="font-mono text-[var(--ink)]">main</code>.
            For the authoritative milestone table and fidelity tags, see{" "}
            <a
              href={`${REPO_BLOB}/docs/roadmap.md`}
              target="_blank"
              rel="noopener noreferrer"
              className="font-mono text-[var(--accent)] hover:underline"
            >
              docs/roadmap.md
            </a>
            .
          </p>
        </div>
      </section>

      <section className="py-16 border-b border-[var(--border)]">
        <div className="w-full max-w-[1200px] mx-auto px-6 space-y-14">
          <div>
            <h2 className="type-heading text-[var(--emerald)]">
              Available Today: Milestone 1
            </h2>
            <ul className="mt-5 border-t border-[var(--border-strong)] divide-y divide-[var(--border)]">
              {AVAILABLE_M1.map((item) => (
                <li key={item} className="py-3.5 text-base text-[var(--ink)]">
                  {item}
                </li>
              ))}
            </ul>
          </div>

          <div>
            <h2 className="type-heading text-[var(--emerald)]">
              Available Today: Milestone 2 Foundations &amp; Shipped Capabilities
            </h2>
            <ul className="mt-5 border-t border-[var(--border-strong)] divide-y divide-[var(--border)]">
              {AVAILABLE_M2.map((item) => (
                <li
                  key={item.refText}
                  className="py-3.5 flex flex-wrap items-baseline justify-between gap-3 text-base"
                >
                  <span className="text-[var(--ink)]">{item.label}</span>
                  <span className="font-mono text-sm space-x-3">
                    <a
                      href={item.href}
                      target="_blank"
                      rel="noopener noreferrer"
                      className="text-[var(--accent)] hover:underline"
                    >
                      {item.refText}
                    </a>
                    <a
                      href={item.extra.href}
                      target="_blank"
                      rel="noopener noreferrer"
                      className="text-[var(--muted)] hover:text-[var(--ink)] hover:underline"
                    >
                      {item.extra.label}
                    </a>
                  </span>
                </li>
              ))}
            </ul>
          </div>

          <div>
            <h2 className="type-heading text-[var(--amber)]">
              In Review / Active Design: Milestone 2
            </h2>
            <ul className="mt-5 border-t border-[var(--border-strong)] divide-y divide-[var(--border)]">
              {IN_REVIEW_M2.map((item) => (
                <li
                  key={item.refText}
                  className="py-3.5 flex flex-wrap items-baseline justify-between gap-3 text-base"
                >
                  <span>{item.label}</span>
                  <span className="font-mono text-sm space-x-3">
                    <a
                      href={item.href}
                      target="_blank"
                      rel="noopener noreferrer"
                      className="text-[var(--accent)] hover:underline"
                    >
                      {item.refText}
                    </a>
                    <a
                      href={item.extra.href}
                      target="_blank"
                      rel="noopener noreferrer"
                      className="text-[var(--muted)] hover:text-[var(--ink)] hover:underline"
                    >
                      {item.extra.label}
                    </a>
                  </span>
                </li>
              ))}
            </ul>
          </div>

          <div>
            <h2 className="type-heading text-[var(--ink)]">
              Planned: Milestone 2 and Beyond
            </h2>
            <ul className="mt-5 border-t border-[var(--border-strong)] divide-y divide-[var(--border)]">
              {PLANNED_M2.map((item) => (
                <li
                  key={item.refText}
                  className="py-3.5 flex flex-wrap items-baseline justify-between gap-3 text-base text-[var(--muted)]"
                >
                  <span>{item.label}</span>
                  <a
                    href={item.href}
                    target="_blank"
                    rel="noopener noreferrer"
                    className="font-mono text-sm text-[var(--accent)] hover:underline"
                  >
                    {item.refText}
                  </a>
                </li>
              ))}
            </ul>
            <p className="mt-5 text-sm text-[var(--muted)]">
              Future exploration includes disputes and chargebacks, clearing and netting, ISO 20022
              adapters, and FX conversion as documented in{" "}
              <a
                href={`${REPO_BLOB}/docs/roadmap.md`}
                target="_blank"
                rel="noopener noreferrer"
                className="font-mono text-[var(--accent)] hover:underline"
              >
                docs/roadmap.md
              </a>
              .
            </p>
          </div>
        </div>
      </section>
    </main>
  );
}
