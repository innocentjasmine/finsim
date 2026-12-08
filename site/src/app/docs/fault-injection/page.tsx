import type { Metadata } from "next";
import { CopyCode } from "@/components/CopyCode";
import { DocsShell } from "@/components/DocsShell";
import { createPageMetadata } from "@/lib/metadata";

export const metadata: Metadata = createPageMetadata({
  title: "Fault Injection & Scenario Replay",
  description:
    "Configure DELAY, TIMEOUT, DUPLICATE_DELIVERY, and RESPONSE_LOST_AFTER_PROCESSING fault rules with seeded PRNG and deterministic finsim/scenario/v1 replay.",
  path: "/docs/fault-injection",
  type: "article",
});

export default function FaultInjectionDocsPage() {
  return (
    <DocsShell
      title="Fault Injection & Deterministic Replay"
      description="Inject reproducible distributed-system failures at specific transfer stages and verify byte-level trace determinism with finsim/scenario/v1."
      sourcePath="docs/scenarios/lost-credit-timeout-and-recovery.yaml"
    >
      <section>
        <h2 className="type-heading">OpenAPI FaultRule types & Scenario DSL behaviors</h2>
        <div className="mt-4 overflow-x-auto">
          <table className="w-full border-collapse text-sm">
            <thead>
              <tr className="border-b border-[var(--border-strong)] text-left text-[var(--muted)]">
                <th className="py-3 pr-4 font-semibold">Fault type</th>
                <th className="py-3 font-semibold">Simulated failure</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[var(--border)]">
              <tr>
                <td className="py-3 pr-4 font-mono">DELAY</td>
                <td className="py-3">
                  Adds configurable latency before forwarding or returning a participant call.
                </td>
              </tr>
              <tr>
                <td className="py-3 pr-4 font-mono">TIMEOUT</td>
                <td className="py-3">
                  Simulates an unresponsive leg so FinSim transitions the transfer to UNKNOWN.
                </td>
              </tr>
              <tr>
                <td className="py-3 pr-4 font-mono">DUPLICATE_DELIVERY</td>
                <td className="py-3">
                  Delivers the same payment leg more than once to test participant Idempotency-Key
                  handling.
                </td>
              </tr>
              <tr>
                <td className="py-3 pr-4 font-mono">
                  RESPONSE_LOST_AFTER_PROCESSING{" "}
                  <span className="font-sans text-[var(--muted)]">(Scenario DSL TIMEOUT behavior)</span>
                </td>
                <td className="py-3">
                  Configured as a <code className="font-mono">TIMEOUT</code> behavior in{" "}
                  <code className="font-mono">finsim/scenario/v1</code>: allows the participant to
                  commit the leg, then drops the HTTP response before it reaches FinSim (exposing
                  this behavior directly on <code className="font-mono">/api/v1/faults</code> is
                  tracked in #189).
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <section>
        <h2 className="type-heading">Seeded PRNG and Scenario DSL</h2>
        <p className="mt-2 text-[var(--muted)]">
          Fault probabilities use a deterministic seeded PRNG so probabilistic failure tests remain
          reproducible in CI and university labs. Declarative{" "}
          <code className="font-mono text-[var(--ink)]">finsim/scenario/v1</code> YAML or JSON
          fixtures script fault rules, transfers, virtual-clock{" "}
          <code className="font-mono text-[var(--ink)]">ADVANCE_TIME</code> steps, and resolution
          checks in one file:
        </p>
        <div className="mt-4">
          <CopyCode
            code={`finsim scenario run docs/scenarios/lost-credit-timeout-and-recovery.yaml --verify-replay`}
          />
        </div>
      </section>
    </DocsShell>
  );
}
