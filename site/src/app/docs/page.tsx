import type { Metadata } from "next";
import Link from "next/link";
import { DocsShell } from "@/components/DocsShell";
import { createPageMetadata } from "@/lib/metadata";
import { DOCS_NAV, REPO_BLOB } from "@/lib/site-config";

export const metadata: Metadata = createPageMetadata({
  title: "Documentation",
  description:
    "Technical documentation for FinSim architecture, the finsim/v1 participant contract, ADR 0001 UNKNOWN reconciliation, fault injection, and scenario replay.",
  path: "/docs",
});

export default function DocsHubPage() {
  return (
    <DocsShell
      title="Documentation"
      description="Technical references for connecting participants over finsim/v1, injecting deterministic faults, and reconciling ambiguous payment outcomes."
      sourcePath="README.md"
    >
      <div className="border-t border-[var(--border-strong)] divide-y divide-[var(--border)]">
        {DOCS_NAV.filter((d) => d.href !== "/docs").map((guide) => (
          <Link
            key={guide.href}
            href={guide.href}
            className="block py-6 group"
          >
            <h2 className="text-base font-bold text-[var(--ink)] group-hover:text-[var(--accent)] transition-colors duration-150">
              {guide.title}
            </h2>
            <p className="mt-1.5 text-base text-[var(--muted)]">{guide.summary}</p>
          </Link>
        ))}
      </div>

      <section className="pt-4">
        <h2 className="type-heading">Authoritative repository sources</h2>
        <p className="mt-2 text-base text-[var(--muted)]">
          To keep documentation synchronized with <code className="font-mono">main</code>, these
          files in the repository remain the single source of truth:
        </p>
        <ul className="mt-4 space-y-2 text-base">
          <li>
            <a
              href={`${REPO_BLOB}/contract/finsim-v1.openapi.yaml`}
              target="_blank"
              rel="noopener noreferrer"
              className="font-mono text-[var(--accent)] underline"
            >
              contract/finsim-v1.openapi.yaml
            </a>{" "}
            for the normative HTTP/JSON participant contract.
          </li>
          <li>
            <a
              href={`${REPO_BLOB}/docs/adr/0001-resolving-unknown-transfers.md`}
              target="_blank"
              rel="noopener noreferrer"
              className="font-mono text-[var(--accent)] underline"
            >
              docs/adr/0001-resolving-unknown-transfers.md
            </a>{" "}
            for UNKNOWN transfer reconciliation semantics.
          </li>
          <li>
            <a
              href={`${REPO_BLOB}/docs/roadmap.md`}
              target="_blank"
              rel="noopener noreferrer"
              className="font-mono text-[var(--accent)] underline"
            >
              docs/roadmap.md
            </a>{" "}
            for completed Milestone 1, active Milestone 2 and planned Milestone 3 work.
          </li>
          <li><a className="text-[var(--accent)] underline" href={`${REPO_BLOB}/docs/api-catalogue.md`}>API catalogue</a> with implemented and proposed endpoints.</li>
          <li><a className="text-[var(--accent)] underline" href={`${REPO_BLOB}/docs/known-limitations.md`}>Known limitations</a> and safe ways to reproduce results.</li>
        </ul>
      </section>
    </DocsShell>
  );
}
