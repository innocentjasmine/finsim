import Link from "next/link";
import { BrandMark } from "@/components/BrandMark";
import { REPO_BLOB, REPO_URL } from "@/lib/site-config";

export function SiteFooter() {
  return (
    <footer className="border-t border-[var(--border)] bg-[var(--bg)] text-sm text-[var(--muted)]">
      <div className="w-full max-w-[1200px] mx-auto px-6 py-12 grid grid-cols-1 md:grid-cols-4 gap-8">
        <div className="md:col-span-2">
          <Link
            href="/"
            className="inline-flex items-center gap-2.5 text-base font-bold text-[var(--ink)] tracking-[-0.02em]"
          >
            <BrandMark className="h-6 w-6" />
            <span>FinSim</span>
          </Link>
          <p className="mt-3 max-w-[48ch] leading-relaxed">
            Open-source financial network simulator licensed under Apache 2.0. All simulated
            institutions, accounts, and balances carry{" "}
            <code className="font-mono text-[var(--ink)] [overflow-wrap:anywhere]">&quot;provenance&quot;: &quot;SYNTHETIC&quot;</code>.
          </p>
        </div>

        <div>
          <h3 className="text-sm font-semibold text-[var(--ink)]">Documentation</h3>
          <ul className="mt-3 space-y-2">
            <li>
              <Link href="/quickstart" className="hover:text-[var(--ink)] transition-colors duration-150">
                Quickstart
              </Link>
            </li>
            <li>
              <Link href="/docs/architecture" className="hover:text-[var(--ink)] transition-colors duration-150">
                Architecture
              </Link>
            </li>
            <li>
              <Link href="/docs/contract" className="hover:text-[var(--ink)] transition-colors duration-150">
                finsim/v1 Contract
              </Link>
            </li>
            <li>
              <Link
                href="/docs/unknown-reconciliation"
                className="hover:text-[var(--ink)] transition-colors duration-150"
              >
                UNKNOWN Reconciliation
              </Link>
            </li>
            <li>
              <Link href="/docs/fault-injection" className="hover:text-[var(--ink)] transition-colors duration-150">
                Fault Injection
              </Link>
            </li>
          </ul>
        </div>

        <div>
          <h3 className="text-sm font-semibold text-[var(--ink)]">Project</h3>
          <ul className="mt-3 space-y-2">
            <li>
              <Link href="/roadmap" className="hover:text-[var(--ink)] transition-colors duration-150">
                Roadmap
              </Link>
            </li>
            <li>
              <Link href="/academia" className="hover:text-[var(--ink)] transition-colors duration-150">
                Academic &amp; Research
              </Link>
            </li>
            <li>
              <Link href="/contributing" className="hover:text-[var(--ink)] transition-colors duration-150">
                Contributing
              </Link>
            </li>
            <li>
              <Link href="/about" className="hover:text-[var(--ink)] transition-colors duration-150">
                About FinSim
              </Link>
            </li>
            <li>
              <a
                href={`${REPO_BLOB}/LICENSE`}
                target="_blank"
                rel="noopener noreferrer"
                className="hover:text-[var(--ink)] transition-colors duration-150"
              >
                Apache 2.0 License
              </a>
            </li>
            <li>
              <a
                href={REPO_URL}
                target="_blank"
                rel="noopener noreferrer"
                className="hover:text-[var(--ink)] transition-colors duration-150"
              >
                GitHub Repository
              </a>
            </li>
          </ul>
        </div>
      </div>
    </footer>
  );
}
