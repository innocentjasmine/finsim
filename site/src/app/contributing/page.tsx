import type { Metadata } from "next";
import { CopyCode } from "@/components/CopyCode";
import { createPageMetadata } from "@/lib/metadata";
import { REPO_BLOB, REPO_ISSUES } from "@/lib/site-config";

export const metadata: Metadata = createPageMetadata({
  title: "Contributing",
  description:
    "Contribute to Apache 2.0 FinSim: DCO commit sign-off, Spotless/Gradle/Vitest verification scripts, ADR governance, and mentored good first issues.",
  path: "/contributing",
});

export default function ContributingPage() {
  return (
    <main className="pt-[68px]">
      <section className="py-16 border-b border-[var(--border)]">
        <div className="w-full max-w-[1200px] mx-auto px-6">
          <h1 className="text-[clamp(2.25rem,4vw,3.5rem)] font-bold tracking-[-0.035em] leading-[1.06] max-w-[20ch]">
            Contribute to FinSim.
          </h1>
          <p className="mt-5 text-base text-[var(--muted)] max-w-[60ch]">
            FinSim welcomes participant implementations, fault-injection scenarios, chaos tests,
            Cockpit improvements, and documentation updates under Apache 2.0.
          </p>
        </div>
      </section>

      <section className="py-16">
        <div className="w-full max-w-[1200px] mx-auto px-6">
          <div className="max-w-[72ch] space-y-10">
          <div>
            <h2 className="type-heading">Project guidelines</h2>
            <ul className="mt-4 border-t border-[var(--border-strong)] divide-y divide-[var(--border)] text-base">
              <li className="py-3.5">
                <a
                  href={`${REPO_BLOB}/CONTRIBUTING.md`}
                  target="_blank"
                  rel="noopener noreferrer"
                  className="font-mono text-[var(--accent)] underline"
                >
                  CONTRIBUTING.md
                </a>{" "}
                for workflow, branch conventions, and PR expectations.
              </li>
              <li className="py-3.5">
                <a
                  href={`${REPO_BLOB}/CODE_OF_CONDUCT.md`}
                  target="_blank"
                  rel="noopener noreferrer"
                  className="font-mono text-[var(--accent)] underline"
                >
                  CODE_OF_CONDUCT.md
                </a>{" "}
                for community standards.
              </li>
              <li className="py-3.5">
                <a
                  href={`${REPO_BLOB}/GOVERNANCE.md`}
                  target="_blank"
                  rel="noopener noreferrer"
                  className="font-mono text-[var(--accent)] underline"
                >
                  GOVERNANCE.md
                </a>{" "}
                for maintainer decision-making and ADR review rules.
              </li>
            </ul>
          </div>

          <div>
            <h2 className="type-heading">DCO sign-off and local verification</h2>
            <p className="mt-2 text-base text-[var(--muted)]">
              CI requires Developer Certificate of Origin sign-off on every commit. Run the local
              verification script before opening a pull request:
            </p>
            <div className="mt-4">
              <CopyCode
                code={`# Commit with DCO sign-off
git commit -s -m "feat(site): add docs guide"

# Run full local verification (Linux/macOS or Windows PowerShell)
./scripts/verify.sh
.\\scripts\\verify.ps1`}
              />
            </div>
          </div>

          <div>
            <h2 className="type-heading">Find an issue to work on</h2>
            <p className="mt-2 text-base text-[var(--muted)]">
              Browse{" "}
              <a
                href={`${REPO_ISSUES}?q=is%3Aissue+is%3Aopen+label%3Agood-first-issue`}
                target="_blank"
                rel="noopener noreferrer"
                className="font-mono text-[var(--accent)] underline"
              >
                good first issue
              </a>{" "}
              and{" "}
              <a
                href={`${REPO_ISSUES}?q=is%3Aissue+is%3Aopen+label%3A%22help+wanted%22`}
                target="_blank"
                rel="noopener noreferrer"
                className="font-mono text-[var(--accent)] underline"
              >
                help wanted
              </a>{" "}
              issues on GitHub. Check the assignee and discuss scope before starting. See the{" "}
              <a className="text-[var(--accent)] underline" href={`${REPO_ISSUES}/300`}>Milestone 2 tracker</a>{" "}
              for dependencies, priorities and test cases.
            </p>
          </div>
          </div>
        </div>
      </section>
    </main>
  );
}
