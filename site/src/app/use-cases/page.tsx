import type { Metadata } from "next";
import Link from "next/link";
import { createPageMetadata } from "@/lib/metadata";

export const metadata: Metadata = createPageMetadata({
  title: "Use Cases",
  description:
    "How payment engineers and QA teams test idempotency, UNKNOWN timeout reconciliation, chaos CI suites, and multi-language participants over finsim/v1.",
  path: "/use-cases",
});

const USE_CASES = [
  {
    title: "Verify participant idempotency before production",
    body: "Connect your bank or ledger service to FinSim over finsim/v1, enable DUPLICATE_DELIVERY and RESPONSE_LOST_AFTER_PROCESSING, and confirm your account balances never suffer double debits or double credits.",
    link: { label: "Read the finsim/v1 Contract", href: "/docs/contract" },
  },
  {
    title: "Rehearse UNKNOWN transfer reconciliation",
    body: "Test how your operations tooling and downstream services handle 409 RECONCILIATION_REQUIRED, forward resolution (RETRY_CREDIT), debit reversal (REVERSE_DEBIT), and needsManualReview escalation.",
    link: { label: "Explore ADR 0001", href: "/docs/unknown-reconciliation" },
  },
  {
    title: "Run deterministic chaos suites in CI",
    body: "Package multi-step failure scenarios as finsim/scenario/v1 YAML fixtures and execute finsim scenario run --verify-replay in continuous integration to catch regression in trace determinism.",
    link: { label: "See Fault Injection & Replay", href: "/docs/fault-injection" },
  },
  {
    title: "Onboard engineers to interbank payment mechanics",
    body: "Give new backend engineers a safe, local Sandbox Cockpit where they can trigger faults, watch live balance updates across bank-a and bank-b, and inspect raw HTTP traces without touching real rails.",
    link: { label: "Open Quickstart", href: "/quickstart" },
  },
];

export default function UseCasesPage() {
  return (
    <main className="pt-[68px]">
      <section className="py-16 border-b border-[var(--border)]">
        <div className="w-full max-w-[1200px] mx-auto px-6">
          <h1 className="text-[clamp(2.25rem,4vw,3.5rem)] font-bold tracking-[-0.035em] leading-[1.06] max-w-[20ch]">
            Practical engineering workflows for resilient payment systems.
          </h1>
          <p className="mt-5 text-base text-[var(--muted)] max-w-[60ch]">
            FinSim turns rare production incidents (lost acknowledgements, duplicate deliveries,
            partial outages) into repeatable local experiments.
          </p>
        </div>
      </section>

      <section className="py-16">
        <div className="w-full max-w-[1200px] mx-auto px-6 grid grid-cols-1 md:grid-cols-2 border-t border-l border-[var(--border)]">
          {USE_CASES.map((item) => (
            <article
              key={item.title}
              className="p-8 border-r border-b border-[var(--border)] flex flex-col justify-between gap-6"
            >
              <div>
                <h2 className="text-base font-bold text-[var(--ink)]">{item.title}</h2>
                <p className="mt-3 text-base text-[var(--muted)]">{item.body}</p>
              </div>
              <Link
                href={item.link.href}
                className="text-sm font-semibold text-[var(--accent)] hover:underline"
              >
                {item.link.label}
              </Link>
            </article>
          ))}
        </div>
      </section>
    </main>
  );
}
