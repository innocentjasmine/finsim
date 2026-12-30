import type { Metadata } from "next";
import { DocsShell } from "@/components/DocsShell";
import { createPageMetadata } from "@/lib/metadata";

export const metadata: Metadata = createPageMetadata({
  title: "System Architecture",
  description:
    "Spring Modulith boundaries, ArchUnit rules, PostgreSQL 17 migrations, isolated participant HTTP boundaries, and Docker Compose topology in FinSim.",
  path: "/docs/architecture",
  type: "article",
});

export default function ArchitectureDocsPage() {
  return (
    <DocsShell
      title="Architecture"
      description="FinSim enforces strict module boundaries with Spring Modulith and ArchUnit while keeping participant banks decoupled over HTTP."
      sourcePath="docs/database.md"
    >
      <section>
        <h2 className="type-heading">Gradle modules</h2>
        <div className="mt-4 overflow-x-auto">
          <table className="w-full border-collapse text-sm">
            <thead>
              <tr className="border-b border-[var(--border-strong)] text-left text-[var(--muted)]">
                <th className="py-3 pr-4 font-semibold">Module</th>
                <th className="py-3 font-semibold">Responsibility</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[var(--border)]">
              <tr>
                <td className="py-3 pr-4 font-mono">finsim-core</td>
                <td className="py-3">
                  Transfer aggregate root, state machine transitions, idempotency, ADR 0001
                  resolution, ISO 20022 reason codes, and double-entry ledger invariants.
                </td>
              </tr>
              <tr>
                <td className="py-3 pr-4 font-mono">finsim-registry</td>
                <td className="py-3">
                  Institution and network registration, SSRF protection, and capability-based
                  routing checks.
                </td>
              </tr>
              <tr>
                <td className="py-3 pr-4 font-mono">finsim-sim</td>
                <td className="py-3">
                  Deterministic fault injection rules, seeded PRNG, Scenario DSL runner,
                  DiscreteVirtualClock, and SimulationCoordinator lifecycle gate.
                </td>
              </tr>
              <tr>
                <td className="py-3 pr-4 font-mono">finsim-api</td>
                <td className="py-3">
                  Spring Boot HTTP controllers, PostgreSQL 17 + Flyway persistence, double-entry
                  ledger accounting, and execution trace queries.
                </td>
              </tr>
              <tr>
                <td className="py-3 pr-4 font-mono">finsim-cli</td>
                <td className="py-3">
                  Command-line runner for transfers, faults, traces, scenario replay, and{" "}
                  <code className="font-mono">finsim verify --url</code>.
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <section>
        <h2 className="type-heading">Participant boundaries</h2>
        <p className="mt-2 text-[var(--muted)]">
          FinSim never mutates an institution&apos;s database directly. Every debit, credit, status
          query, and reversal travels over the versioned <code className="font-mono">finsim/v1</code>{" "}
          HTTP contract, so participants can be written in Java, Python, Node.js, Go, or any other
          runtime.
        </p>
      </section>

      <section>
        <h2 className="type-heading">Persistence and local Compose</h2>
        <p className="mt-2 text-[var(--muted)]">
          PostgreSQL 17 stores transfers, append-only state history, registry records, fault rules,
          trace events, ATM withdrawal records, run-scoped double-entry ledger tables, simulation
          snapshot/lifecycle metadata (<code className="font-mono">V10</code>), card authorizations
          (<code className="font-mono">V11</code>), transfer history indexes (
          <code className="font-mono">V12</code>), legacy table cleanup (
          <code className="font-mono">V13</code>), journal &amp; ATM commit invariants (
          <code className="font-mono">V14</code>), durable capture settlement ownership (
          <code className="font-mono">V15</code>), and interrupted simulation run tracking (
          <code className="font-mono">V16</code>) via Flyway migrations. Running{" "}
          <code className="font-mono">docker compose up -d</code> boots PostgreSQL 17, the FinSim
          API, two Java sample banks (<code className="font-mono">bank-a</code> and{" "}
          <code className="font-mono">bank-b</code>), and the Java ATM participant (
          <code className="font-mono">atm-01</code>) seeded into the{" "}
          <code className="font-mono">sandbox</code> network.
        </p>
      </section>
      <section className="space-y-3">
        <h2 className="type-heading">What a reset changes</h2>
        <p>Snapshot, restore and reset operate on platform state. Restore and reset open a new run and retain the previous journal. Scheduled callbacks belong to the current JVM boot. A snapshot from an earlier boot returns 422 SNAPSHOT_INCOMPATIBLE.</p>
        <p>Independent banks and ATMs keep their own balances and cassettes. The browser demo has separate in-memory state. Use the isolated Java scenario to compare identical starting fixtures.</p>
        <p>Card holds reserve funds in the platform ledger. Capture uses ordinary participant payment legs. The platform exposes authorization endpoints while the Cockpit view is planned.</p>
      </section>
    </DocsShell>
  );
}
