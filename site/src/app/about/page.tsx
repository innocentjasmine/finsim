import type { Metadata } from "next";
import { createPageMetadata } from "@/lib/metadata";
import { REPO_BLOB, REPO_URL } from "@/lib/site-config";

export const metadata: Metadata = createPageMetadata({
  title: "About FinSim",
  description:
    "FinSim mission, pre-alpha open-source governance under Apache 2.0, and our strict synthetic boundary where every simulated entity is labeled SYNTHETIC.",
  path: "/about",
});

export default function AboutPage() {
  return (
    <main className="pt-[68px]">
      <section className="py-16 border-b border-[var(--border)]">
        <div className="w-full max-w-[1200px] mx-auto px-6">
          <div className="max-w-[72ch]">
          <h1 className="text-[clamp(2.25rem,4vw,3.5rem)] font-bold tracking-[-0.035em] leading-[1.06]">
            An open-source environment for understanding distributed financial failures.
          </h1>
          <p className="mt-5 text-base text-[var(--muted)] leading-relaxed">
            Most payment sandboxes mock a single provider&apos;s happy path. FinSim exists so
            engineers, students, and researchers can connect independent financial services,
            deliberately inject distributed-system faults, and observe how real payment networks
            recover and reconcile.
          </p>
          </div>
        </div>
      </section>

      <section className="py-16">
        <div className="w-full max-w-[1200px] mx-auto px-6">
          <div className="max-w-[72ch] space-y-10">
          <div>
            <h2 className="type-heading">Strict synthetic boundary</h2>
            <p className="mt-2 text-base text-[var(--muted)] leading-relaxed">
              FinSim is a simulation environment, not a production payment network. It never holds
              real money, never connects to live banking rails, and does not certify regulatory
              compliance. Every simulated institution, account, and balance carries{" "}
              <code className="font-mono text-[var(--ink)]">
                &quot;provenance&quot;: &quot;SYNTHETIC&quot;
              </code>
              .
            </p>
          </div>

          <div>
            <h2 className="type-heading">Open-source license</h2>
            <p className="mt-2 text-base text-[var(--muted)] leading-relaxed">
              FinSim is licensed under the{" "}
              <a
                href={`${REPO_BLOB}/LICENSE`}
                target="_blank"
                rel="noopener noreferrer"
                className="text-[var(--accent)] hover:underline"
              >
                Apache License 2.0
              </a>{" "}
              and developed openly on{" "}
              <a
                href={REPO_URL}
                target="_blank"
                rel="noopener noreferrer"
                className="text-[var(--accent)] hover:underline"
              >
                GitHub
              </a>
              .
            </p>
          </div>
          </div>
        </div>
      </section>
    </main>
  );
}
