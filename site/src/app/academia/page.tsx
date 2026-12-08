import type { Metadata } from "next";
import { CopyCode } from "@/components/CopyCode";
import { createPageMetadata } from "@/lib/metadata";
import { REPO_BLOB } from "@/lib/site-config";

export const metadata: Metadata = createPageMetadata({
  title: "Academic & Research Labs",
  description:
    "Teach distributed financial systems safely with reproducible Scenario DSL chaos labs, multi-language participant assignments, and CITATION.cff metadata.",
  path: "/academia",
});

const BIBTEX = `@software{lal_finsim_2026,
  author       = {Lal, Mohan},
  title        = {FinSim: An Open-Source Simulator for Financial Networks and Distributed Systems Resilience},
  version      = {0.1.0-pre-alpha},
  year         = {2026},
  month        = nov,
  license      = {Apache-2.0},
  url          = {https://github.com/mhnuk2007/finsim}
}`;

export default function AcademiaPage() {
  return (
    <main className="pt-[68px]">
      <section className="py-16 border-b border-[var(--border)]">
        <div className="w-full max-w-[1200px] mx-auto px-6">
          <h1 className="text-[clamp(2.25rem,4vw,3.5rem)] font-bold tracking-[-0.035em] leading-[1.06] max-w-[22ch]">
            Learn distributed financial systems by breaking them safely.
          </h1>
          <p className="mt-5 text-base text-[var(--muted)] max-w-[62ch]">
            FinSim provides educators and researchers with a self-contained, synthetic interbank
            environment for studying idempotency, consensus-free forward recovery, fault injection,
            and deterministic trace replay.
          </p>
        </div>
      </section>

      <section className="py-16 border-b border-[var(--border)]">
        <div className="w-full max-w-[1200px] mx-auto px-6 grid grid-cols-1 lg:grid-cols-2 gap-12">
          <div>
            <h2 className="type-heading">
              Classroom lab exercises
            </h2>
            <p className="mt-3 text-base text-[var(--muted)]">
              Students can implement a participant bank in Java, Python, Node.js, or Go, pass the
              8-phase <code className="font-mono text-[var(--ink)]">finsim verify --url</code>{" "}
              conformance suite, and inspect how their implementation survives injected timeouts
              and duplicate deliveries.
            </p>
            <p className="mt-4 text-base text-[var(--muted)]">
              Read the full instructor and student walkthrough in{" "}
              <a
                href={`${REPO_BLOB}/docs/academic-lab-guide.md`}
                target="_blank"
                rel="noopener noreferrer"
                className="font-mono text-[var(--accent)] hover:underline"
              >
                docs/academic-lab-guide.md
              </a>
              .
            </p>
          </div>

          <div>
            <h2 className="type-heading">
              Reproducibility and citation
            </h2>
            <p className="mt-3 text-base text-[var(--muted)]">
              Experiments use seeded PRNG fault rules and declarative{" "}
              <code className="font-mono text-[var(--ink)]">finsim/scenario/v1</code> fixtures so
              traces can be re-executed with{" "}
              <code className="font-mono text-[var(--ink)]">--verify-replay</code>. Cite FinSim
              using{" "}
              <a
                href={`${REPO_BLOB}/CITATION.cff`}
                target="_blank"
                rel="noopener noreferrer"
                className="font-mono text-[var(--accent)] hover:underline"
              >
                CITATION.cff
              </a>
              :
            </p>
            <div className="mt-4">
              <CopyCode code={BIBTEX} />
            </div>
          </div>
        </div>
      </section>
    </main>
  );
}
