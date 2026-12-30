import type { Metadata } from "next";
import {
  CockpitShowcase,
  ConformanceBench,
  FlightRecorderWalkthrough,
  HeroFlightDeck,
} from "@/components/HomeInteractive";
import { JsonLd } from "@/components/JsonLd";
import { createPageMetadata } from "@/lib/metadata";
import { HOME_FAQS, buildHomeJsonLd } from "@/lib/structured-data";

export const metadata: Metadata = createPageMetadata({
  title: "FinSim — Open-Source Financial Network Simulator",
  description:
    "Open-source synthetic financial network simulator for testing distributed payment failures, idempotency, fault injection, and UNKNOWN reconciliation.",
  path: "/",
  isHome: true,
});

export default function HomePage() {
  return (
    <main>
      <JsonLd data={buildHomeJsonLd()} />
      <HeroFlightDeck />

      {/* Why FinSim: sticky-left editorial narrative */}
      <section className="py-24 bg-[var(--surface)] border-b border-[var(--border)]">
        <div className="w-full max-w-[1200px] mx-auto px-6 grid grid-cols-1 lg:grid-cols-[0.95fr_1.05fr] gap-16 items-start">
          <div className="lg:sticky lg:top-28">
            <h2 className="text-[clamp(1.85rem,2.8vw,2.5rem)] font-bold tracking-[-0.03em] leading-[1.12] max-w-[22ch]">
              Payment systems are easy to demonstrate. Distributed failures are harder to
              understand.
            </h2>
            <p className="mt-4 text-base text-[var(--muted)] max-w-[52ch]">
              A successful payment proves services can communicate. A failed payment tests whether
              the network can recover without losing money, duplicating credits, or guessing.
            </p>
          </div>

          <div className="border-t border-[var(--border-strong)] divide-y divide-[var(--border)]">
            <article className="py-8">
              <h3 className="text-base font-bold text-[var(--ink)]">
                Model independent financial participants
              </h3>
              <p className="mt-2.5 text-base text-[var(--muted)] max-w-[54ch]">
                Connect independently operated institutions through the versioned{" "}
                <code className="font-mono text-[var(--ink)]">finsim/v1</code> HTTP contract while
                each participant retains ownership of its own account state.
              </p>
              <div className="mt-3 font-mono text-sm [overflow-wrap:anywhere] text-[var(--accent)]">
                finsim/v1 HTTP/JSON · Independent state ownership
              </div>
            </article>

            <article className="py-8">
              <h3 className="text-base font-bold text-[var(--ink)]">
                Inject distributed-system failures on demand
              </h3>
              <p className="mt-2.5 text-base text-[var(--muted)] max-w-[54ch]">
                Experiment with controlled{" "}
                <code className="font-mono text-[var(--ink)]">DELAY</code>,{" "}
                <code className="font-mono text-[var(--ink)]">TIMEOUT</code>, or{" "}
                <code className="font-mono text-[var(--ink)]">DUPLICATE_DELIVERY</code> rules. Set a timeout to{" "}
                <code className="font-mono text-[var(--ink)] [overflow-wrap:anywhere]">
                  RESPONSE_LOST_AFTER_PROCESSING
                </code>{" "}
                to drop the reply after a participant applies the payment. Replay the experiment with{" "}
                <code className="font-mono text-[var(--ink)]">finsim/scenario/v1</code> fixtures.
              </p>
              <div className="mt-3 font-mono text-sm [overflow-wrap:anywhere] text-[var(--accent)]">
                Seeded PRNG · finsim scenario run &lt;file&gt; --verify-replay
              </div>
            </article>

            <article className="py-8">
              <h3 className="text-base font-bold text-[var(--ink)]">
                Treat UNKNOWN as a first-class outcome
              </h3>
              <p className="mt-2.5 text-base text-[var(--muted)] max-w-[54ch]">
                A timeout never proves a payment failed. FinSim isolates uncertain transactions in{" "}
                <code className="font-mono text-[var(--ink)]">UNKNOWN</code>, blocks unsafe retries
                with{" "}
                <code className="font-mono text-[var(--ink)] [overflow-wrap:anywhere]">409 RECONCILIATION_REQUIRED</code>,
                and resolves outcomes forward through ADR 0001.
              </p>
              <div className="mt-3 font-mono text-sm [overflow-wrap:anywhere] text-[var(--accent)]">
                ADR 0001 · Zero duplicate credits
              </div>
            </article>

            <article className="py-8">
              <h3 className="text-base font-bold text-[var(--ink)]">
                Observe transaction behavior end to end
              </h3>
              <p className="mt-2.5 text-base text-[var(--muted)] max-w-[54ch]">
                Inspect state transitions, participant calls, injected faults, and recovery queries
                through structured execution traces and the Simulation Cockpit.
              </p>
              <div className="mt-3 font-mono text-sm [overflow-wrap:anywhere] text-[var(--accent)]">
                GET /api/v1/transfers/&#123;transactionId&#125;/trace
              </div>
            </article>
          </div>
        </div>
      </section>

      <FlightRecorderWalkthrough />
      <ConformanceBench />
      <CockpitShowcase />

      {/* Who is FinSim for */}
      <section className="py-24 border-b border-[var(--border)]">
        <div className="w-full max-w-[1200px] mx-auto px-6">
          <h2 className="text-[clamp(1.85rem,2.8vw,2.5rem)] font-bold tracking-[-0.03em] leading-[1.12] max-w-[26ch]">
            Built for engineers, classrooms, and open-source contributors.
          </h2>
          <div className="mt-12 grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-8">
            <div className="pt-5 border-t border-[var(--border-strong)]">
              <h3 className="text-base font-bold">Payment and backend engineers</h3>
              <p className="mt-2 text-base text-[var(--muted)]">
                Experiment with idempotency, timeouts, duplicate deliveries, and reconciliation
                without touching production payment rails.
              </p>
            </div>
            <div className="pt-5 border-t border-[var(--border-strong)]">
              <h3 className="text-base font-bold">Universities and educators</h3>
              <p className="mt-2 text-base text-[var(--muted)]">
                Teach distributed systems through financial transaction lifecycles, independent
                services, and reproducible lab exercises.
              </p>
            </div>
            <div className="pt-5 border-t border-[var(--border-strong)]">
              <h3 className="text-base font-bold">Researchers</h3>
              <p className="mt-2 text-base text-[var(--muted)]">
                Study consistency, failure recovery, and deterministic scenario replay using
                synthetic data.
              </p>
            </div>
            <div className="pt-5 border-t border-[var(--border-strong)]">
              <h3 className="text-base font-bold">Open-source developers</h3>
              <p className="mt-2 text-base text-[var(--muted)]">
                Build participant implementations, simulation modules, property-based tests, and
                declarative scenarios.
              </p>
            </div>
          </div>
        </div>
      </section>

      {/* Network simulation vs single-endpoint mocks */}
      <section className="py-24 bg-[var(--surface)] border-b border-[var(--border)]">
        <div className="w-full max-w-[1200px] mx-auto px-6">
          <h2 className="text-[clamp(1.85rem,2.8vw,2.5rem)] font-bold tracking-[-0.03em] leading-[1.12] max-w-[28ch]">
            Network simulation vs. single-endpoint mocks and sandboxes.
          </h2>
          <p className="mt-4 text-base text-[var(--muted)] max-w-[64ch]">
            FinSim tests distributed orchestration across independent{" "}
            <code className="font-mono text-[var(--ink)]">finsim/v1</code> participants rather than
            isolated stub responses—keeping all accounts, balances, and traces explicitly labeled{" "}
            <code className="font-mono text-[var(--ink)]">
              &quot;provenance&quot;: &quot;SYNTHETIC&quot;
            </code>
            .
          </p>

          <div className="mt-10 grid grid-cols-1 md:grid-cols-3 gap-8">
            <div className="pt-5 border-t border-[var(--border-strong)]">
              <h3 className="text-base font-bold text-[var(--ink)]">
                Single-endpoint HTTP mocks
              </h3>
              <p className="mt-2 text-base text-[var(--muted)]">
                Tools like WireMock replay static canned responses per URL, leaving cross-institution
                debit/credit state, idempotency conflicts, and forward reconciliation unmodeled.
              </p>
            </div>
            <div className="pt-5 border-t border-[var(--border-strong)]">
              <h3 className="text-base font-bold text-[var(--ink)]">
                Static provider sandboxes
              </h3>
              <p className="mt-2 text-base text-[var(--muted)]">
                Use a gateway sandbox to check vendor integration. In FinSim, select a payment stage for{" "}
                <code className="font-mono text-[var(--ink)] [overflow-wrap:anywhere]">RESPONSE_LOST_AFTER_PROCESSING</code>{" "}
                and replay the same scenario in CI.
              </p>
            </div>
            <div className="pt-5 border-t border-[var(--border-strong)]">
              <h3 className="text-base font-bold text-[var(--ink)]">
                FinSim network simulation (Pre-alpha)
              </h3>
              <p className="mt-2 text-base text-[var(--muted)]">
                Coordinates multi-participant transfers, ADR 0001{" "}
                <code className="font-mono text-[var(--ink)]">UNKNOWN</code> reconciliation, a
                virtual clock, PostgreSQL double-entry invariants, and seeded replay under{" "}
                <code className="font-mono text-[var(--ink)]">finsim/scenario/v1</code>.
              </p>
            </div>
          </div>
        </div>
      </section>

      {/* Engineering FAQ (1:1 parity with FAQPage JSON-LD) */}
      <section id="faq" className="py-24 border-b border-[var(--border)]">
        <div className="w-full max-w-[1200px] mx-auto px-6 grid grid-cols-1 lg:grid-cols-[0.85fr_1.15fr] gap-12 items-start">
          <div>
            <h2 className="text-[clamp(1.85rem,2.8vw,2.5rem)] font-bold tracking-[-0.03em] leading-[1.12] max-w-[20ch]">
              Frequently asked engineering questions.
            </h2>
            <p className="mt-4 text-base text-[var(--muted)] max-w-[44ch]">
              How FinSim models failure recovery, multi-participant contracts, and synthetic
              boundaries today.
            </p>
          </div>

          <dl className="border-t border-[var(--border-strong)] divide-y divide-[var(--border)]">
            {HOME_FAQS.map((item) => (
              <div key={item.question} className="py-6">
                <dt className="text-base font-bold text-[var(--ink)]">{item.question}</dt>
                <dd className="mt-2 text-base text-[var(--muted)] leading-relaxed">
                  {item.answer}
                </dd>
              </div>
            ))}
          </dl>
        </div>
      </section>

      {/* Honest boundaries */}
      <section className="py-24 bg-[var(--surface)]">
        <div className="w-full max-w-[1200px] mx-auto px-6 grid grid-cols-1 lg:grid-cols-[1.2fr_0.8fr] gap-12 items-center">
          <div>
            <h2 className="text-[clamp(1.85rem,2.8vw,2.5rem)] font-bold tracking-[-0.03em] leading-[1.12] max-w-[24ch]">
              A simulation environment, not a production payment network.
            </h2>
            <p className="mt-4 text-base text-[var(--muted)] max-w-[58ch]">
              FinSim is Apache 2.0 open source. It does not move real money, connect to live
              banking rails, or certify regulatory compliance. Every simulated institution,
              account, and balance carries{" "}
              <code className="font-mono text-[var(--ink)]">
                &quot;provenance&quot;: &quot;SYNTHETIC&quot;
              </code>
              .
            </p>
          </div>
          <pre className="code-block">{`{
  "project": "FinSim",
  "license": "Apache-2.0",
  "provenance": "SYNTHETIC",
  "liveBankingRails": false
}`}</pre>
        </div>
      </section>
    </main>
  );
}
