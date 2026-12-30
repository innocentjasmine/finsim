import type { Metadata } from "next";
import Link from "next/link";
import { createPageMetadata } from "@/lib/metadata";
import { COCKPIT_HREF, IS_EXTERNAL_COCKPIT } from "@/lib/site-config";

export const metadata: Metadata = createPageMetadata({
  title: "Product Overview",
  description:
    "Connect independent bank services over finsim/v1, inject deterministic network faults, and reconcile UNKNOWN payment outcomes without moving real money.",
  path: "/product",
});

export default function ProductPage() {
  return (
    <main className="pt-[68px]">
      <section className="py-16 border-b border-[var(--border)]">
        <div className="w-full max-w-[1200px] mx-auto px-6">
          <h1 className="text-[clamp(2.25rem,4vw,3.5rem)] font-bold tracking-[-0.035em] leading-[1.06] max-w-[20ch]">
            Orchestrate independent banks through one open contract.
          </h1>
          <p className="mt-5 text-base text-[var(--muted)] max-w-[62ch]">
            FinSim separates network orchestration from institution state. Each participant runs as
            an independent HTTP service implementing{" "}
            <code className="font-mono text-[var(--ink)]">finsim/v1</code>, while FinSim manages
            routing, idempotency, fault injection, execution traces, and outcome reconciliation.
          </p>
        </div>
      </section>

      <section className="py-16 border-b border-[var(--border)]">
        <div className="w-full max-w-[1200px] mx-auto px-6">
          <h2 className="type-heading">Network topology and boundaries</h2>
          <div className="mt-6 rounded-md border border-[var(--border)] bg-[var(--surface-elevated)] p-6 overflow-x-auto">
            <svg
              viewBox="0 0 920 260"
              className="w-full min-w-[640px] h-auto"
              role="img"
              aria-label="FinSim architecture diagram showing Bank A, FinSim Orchestrator, Bank B, and PostgreSQL 17"
            >
              {/* Horizontal participant links */}
              <line x1="210" y1="86" x2="335" y2="86" stroke="var(--accent)" strokeWidth="2" />
              <line x1="585" y1="86" x2="710" y2="86" stroke="var(--accent)" strokeWidth="2" />
              {/* Vertical persistence link */}
              <line x1="460" y1="146" x2="460" y2="188" stroke="var(--border-strong)" strokeWidth="2" strokeDasharray="5 4" />

              {/* Bank A */}
              <rect x="20" y="34" width="190" height="104" rx="8" fill="var(--surface)" stroke="var(--border-strong)" strokeWidth="1.5" />
              <text x="115" y="68" textAnchor="middle" fill="var(--ink)" fontSize="15" fontWeight="700">Bank A (Source)</text>
              <text x="115" y="92" textAnchor="middle" fill="var(--muted)" fontFamily="JetBrains Mono, monospace" fontSize="12">samples/bank-java</text>
              <text x="115" y="114" textAnchor="middle" fill="var(--emerald)" fontFamily="JetBrains Mono, monospace" fontSize="12">:9001 · SYNTHETIC</text>

              {/* FinSim Orchestrator */}
              <rect x="335" y="24" width="250" height="122" rx="8" fill="var(--surface-elevated)" stroke="var(--accent)" strokeWidth="2" />
              <text x="460" y="58" textAnchor="middle" fill="var(--ink)" fontSize="16" fontWeight="700">FinSim Orchestrator</text>
              <text x="460" y="84" textAnchor="middle" fill="var(--muted)" fontFamily="JetBrains Mono, monospace" fontSize="12">Registry · Fault Engine</text>
              <text x="460" y="106" textAnchor="middle" fill="var(--muted)" fontFamily="JetBrains Mono, monospace" fontSize="12">Trace · ADR 0001 Resolve</text>
              <text x="460" y="128" textAnchor="middle" fill="var(--accent)" fontFamily="JetBrains Mono, monospace" fontSize="12">finsim-api :8080</text>

              {/* Bank B */}
              <rect x="710" y="34" width="190" height="104" rx="8" fill="var(--surface)" stroke="var(--border-strong)" strokeWidth="1.5" />
              <text x="805" y="68" textAnchor="middle" fill="var(--ink)" fontSize="15" fontWeight="700">Bank B (Dest)</text>
              <text x="805" y="92" textAnchor="middle" fill="var(--muted)" fontFamily="JetBrains Mono, monospace" fontSize="12">samples/bank-java</text>
              <text x="805" y="114" textAnchor="middle" fill="var(--emerald)" fontFamily="JetBrains Mono, monospace" fontSize="12">:9002 · SYNTHETIC</text>

              {/* Edge labels */}
              <text x="272" y="74" textAnchor="middle" fill="var(--accent)" fontFamily="JetBrains Mono, monospace" fontSize="11" fontWeight="600">finsim/v1</text>
              <text x="272" y="104" textAnchor="middle" fill="var(--muted)" fontFamily="JetBrains Mono, monospace" fontSize="11">DEBIT · QUERY</text>
              <text x="648" y="74" textAnchor="middle" fill="var(--accent)" fontFamily="JetBrains Mono, monospace" fontSize="11" fontWeight="600">finsim/v1</text>
              <text x="648" y="104" textAnchor="middle" fill="var(--muted)" fontFamily="JetBrains Mono, monospace" fontSize="11">CREDIT · QUERY</text>

              {/* PostgreSQL 17 */}
              <rect x="355" y="188" width="210" height="52" rx="8" fill="var(--surface)" stroke="var(--border-strong)" strokeWidth="1.5" />
              <text x="460" y="218" textAnchor="middle" fill="var(--ink)" fontFamily="JetBrains Mono, monospace" fontSize="12" fontWeight="600">PostgreSQL 17 + Flyway (:5433)</text>
            </svg>
          </div>

          <div className="mt-10 grid grid-cols-1 md:grid-cols-2 gap-8">
            <div className="pt-5 border-t border-[var(--border-strong)]">
              <h3 className="text-base font-bold">Transfer state machine</h3>
              <p className="mt-2 text-base text-[var(--muted)]">
                Every transfer moves strictly through permitted transitions:{" "}
                <code className="font-mono text-[var(--ink)]">
                  CREATED -&gt; ACCEPTED -&gt; IN_PROGRESS -&gt; COMPLETED | REJECTED | UNKNOWN
                </code>
                . Notice that <code className="font-mono text-[var(--ink)]">FAILED</code> is not
                a transfer state; uncertain timeouts isolate into{" "}
                <code className="font-mono text-[var(--ink)]">UNKNOWN</code> until resolved.
              </p>
            </div>
            <div className="pt-5 border-t border-[var(--border-strong)]">
              <h3 className="text-base font-bold">Network-wide idempotency</h3>
              <p className="mt-2 text-base text-[var(--muted)]">
                Callers supply an{" "}
                <code className="font-mono text-[var(--ink)]">Idempotency-Key</code> header on
                financial mutations (see the API catalogue for per-operation rules). Replaying the
                same key and payload returns the original outcome, while a changed payload returns{" "}
                <code className="font-mono text-[var(--ink)]">409 IDEMPOTENCY_CONFLICT</code>. A
                matching replay of an <code className="font-mono text-[var(--ink)]">UNKNOWN</code>{" "}
                or stale <code className="font-mono text-[var(--ink)]">IN_PROGRESS</code> transfer
                is blocked with{" "}
                <code className="font-mono text-[var(--ink)]">409 RECONCILIATION_REQUIRED</code>{" "}
                until the original transfer is resolved.
              </p>
            </div>
          </div>
        </div>
      </section>

      <section className="py-16">
        <div className="w-full max-w-[1200px] mx-auto px-6">
          <h2 className="type-heading">Available features and planned work</h2>
          <p className="mt-3">Some features currently require the API. Check <Link href="/roadmap#availability" className="text-[var(--accent)] underline">availability by interface</Link> before starting.</p>
          <div className="mt-6 overflow-x-auto">
            <table className="w-full border-collapse text-sm">
              <thead>
                <tr className="border-b border-[var(--border-strong)] text-left text-[var(--muted)]">
                  <th className="py-3 pr-4 font-semibold">Capability</th>
                  <th className="py-3 pr-4 font-semibold">Status</th>
                  <th className="py-3 font-semibold">Reference</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[var(--border)]">
                <tr>
                  <td className="py-3.5 pr-4 font-medium">
                    Transfer orchestration, idempotency, and ADR 0001 UNKNOWN resolution
                  </td>
                  <td className="py-3.5 pr-4 font-mono text-[var(--emerald)]">Available (M1)</td>
                  <td className="py-3.5">
                    <Link href="/docs/unknown-reconciliation" className="text-[var(--accent)] hover:underline">
                      UNKNOWN Reconciliation
                    </Link>
                  </td>
                </tr>
                <tr>
                  <td className="py-3.5 pr-4 font-medium">
                    Deterministic fault injection and Scenario DSL (--verify-replay)
                  </td>
                  <td className="py-3.5 pr-4 font-mono text-[var(--emerald)]">Available (M1)</td>
                  <td className="py-3.5">
                    <Link href="/docs/fault-injection" className="text-[var(--accent)] hover:underline">
                      Fault Injection
                    </Link>
                  </td>
                </tr>
                <tr>
                  <td className="py-3.5 pr-4 font-medium">
                    Simulation Cockpit (web/) with Demo Mode and Live API toggle
                  </td>
                  <td className="py-3.5 pr-4 font-mono text-[var(--emerald)]">Available (M1)</td>
                  <td className="py-3.5">
                    {IS_EXTERNAL_COCKPIT ? (
                      <a
                        href={COCKPIT_HREF}
                        target="_blank"
                        rel="noopener noreferrer"
                        className="text-[var(--accent)] hover:underline"
                      >
                        Launch Cockpit
                      </a>
                    ) : (
                      <Link href="/quickstart" className="text-[var(--accent)] hover:underline">
                        Run via Quickstart
                      </Link>
                    )}
                  </td>
                </tr>
                <tr>
                  <td className="py-3.5 pr-4 font-medium">
                    ATM participant (samples/atm-java), cassette simulation, and partial-dispense reconciliation
                  </td>
                  <td className="py-3.5 pr-4 font-mono text-[var(--emerald)]">Available (M2)</td>
                  <td className="py-3.5">
                    <Link href="/roadmap" className="text-[var(--accent)] hover:underline">
                      ADR 0002 / Roadmap
                    </Link>
                  </td>
                </tr>
                <tr>
                  <td className="py-3.5 pr-4 font-medium">
                    Deterministic Virtual Clock, /api/v1/clock HTTP API, Cockpit clock header controls, and shared prod SimulationControlGuard
                  </td>
                  <td className="py-3.5 pr-4 font-mono text-[var(--emerald)]">Available (M2)</td>
                  <td className="py-3.5">
                    <Link href="/roadmap" className="text-[var(--accent)] hover:underline">
                      ADR 0003 / Roadmap
                    </Link>
                  </td>
                </tr>
                <tr>
                  <td className="py-3.5 pr-4 font-medium">
                    Immutable double-entry ledger, balance conservation, and hold reservations (V9)
                  </td>
                  <td className="py-3.5 pr-4 font-mono text-[var(--emerald)]">Available (M2)</td>
                  <td className="py-3.5">
                    <Link href="/roadmap" className="text-[var(--accent)] hover:underline">
                      Ledger / Roadmap
                    </Link>
                  </td>
                </tr>
                <tr>
                  <td className="py-3.5 pr-4 font-medium">
                    Custom networks, institution status lifecycle (ACTIVE/SUSPENDED), member removal, and prod admin guard
                  </td>
                  <td className="py-3.5 pr-4 font-mono text-[var(--emerald)]">Available (M2)</td>
                  <td className="py-3.5">
                    <Link href="/roadmap" className="text-[var(--accent)] hover:underline">
                      ADR 0007 / Roadmap
                    </Link>
                  </td>
                </tr>
                <tr>
                  <td className="py-3.5 pr-4 font-medium">
                    Simulation state snapshot, restore, and baseline reset (/api/v1/simulations/*, Flyway V10)
                  </td>
                  <td className="py-3.5 pr-4 font-mono text-[var(--emerald)]">Available (M2)</td>
                  <td className="py-3.5">
                    <Link href="/roadmap" className="text-[var(--accent)] hover:underline">
                      ADR 0005 / Roadmap
                    </Link>
                  </td>
                </tr>
                <tr>
                  <td className="py-3.5 pr-4 font-medium">
                    Card authorization lifecycle (/api/v1/authorizations*, Flyway V11, HOLD_CAPTURE, &amp; VirtualClock expiry)
                  </td>
                  <td className="py-3.5 pr-4 font-mono text-[var(--emerald)]">Available (M2)</td>
                  <td className="py-3.5">
                    <Link href="/roadmap" className="text-[var(--accent)] hover:underline">
                      ADR 0004 / Roadmap
                    </Link>
                  </td>
                </tr>
                <tr>
                  <td className="py-3.5 pr-4 font-medium">
                    Paginated transfer history (GET /api/v1/transfers, Flyway V12, finsim transfers CLI, &amp; Cockpit Traces pagination)
                  </td>
                  <td className="py-3.5 pr-4 font-mono text-[var(--emerald)]">Available (M2)</td>
                  <td className="py-3.5">
                    <Link href="/roadmap" className="text-[var(--accent)] hover:underline">
                      ADR 0008 / Roadmap
                    </Link>
                  </td>
                </tr>
                <tr>
                  <td className="py-3.5 pr-4 font-medium">
                    Database-enforced invariants &amp; durable recovery (journal/ATM commit invariants in V14, capture settlement ownership in V15, interrupted run tracking in V16)
                  </td>
                  <td className="py-3.5 pr-4 font-mono text-[var(--emerald)]">Available (M2)</td>
                  <td className="py-3.5">
                    <Link href="/docs/architecture" className="text-[var(--accent)] hover:underline">
                      Architecture Docs
                    </Link>
                  </td>
                </tr>
                <tr>
                  <td className="py-3.5 pr-4 font-medium">
                    Ledger HTTP read APIs (/api/v1/ledger/*, ADR 0006 accepted)
                  </td>
                  <td className="py-3.5 pr-4 font-mono text-[var(--amber)]">Planned (M2)</td>
                  <td className="py-3.5">
                    <Link href="/roadmap" className="text-[var(--accent)] hover:underline">
                      View Roadmap
                    </Link>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>
      </section>
    </main>
  );
}
