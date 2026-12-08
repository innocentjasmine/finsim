import type { Metadata } from "next";
import Link from "next/link";
import { CopyCode } from "@/components/CopyCode";
import { createPageMetadata } from "@/lib/metadata";
import { COCKPIT_HREF, IS_EXTERNAL_COCKPIT, REPO_BLOB } from "@/lib/site-config";

export const metadata: Metadata = createPageMetadata({
  title: "Quickstart Guide",
  description:
    "Launch the FinSim Simulation Cockpit in zero-backend Demo Mode or boot PostgreSQL 17, FinSim API, and sample banks with Docker Compose in five minutes.",
  path: "/quickstart",
});

export default function QuickstartPage() {
  return (
    <main className="pt-[68px]">
      <section className="py-16 border-b border-[var(--border)]">
        <div className="w-full max-w-[1200px] mx-auto px-6">
          <h1 className="text-[clamp(2.25rem,4vw,3.5rem)] font-bold tracking-[-0.035em] leading-[1.06] max-w-[20ch]">
            Run a fault-injected interbank transfer in under five minutes.
          </h1>
          <p className="mt-5 text-base text-[var(--muted)] max-w-[62ch]">
            Start directly in the browser with the Simulation Cockpit&apos;s zero-backend Demo
            Mode, or boot the full PostgreSQL 17 + FinSim API + Java sample bank stack with Docker
            Compose. For full prerequisites, see{" "}
            <a
              href={`${REPO_BLOB}/docs/quickstart.md`}
              target="_blank"
              rel="noopener noreferrer"
              className="text-[var(--accent)] hover:underline"
            >
              docs/quickstart.md
            </a>
            .
          </p>
        </div>
      </section>

      <section className="py-16">
        <div className="w-full max-w-[1200px] mx-auto px-6">
          <div className="max-w-[72ch] space-y-12">
          <div>
            <h2 className="type-heading">
              1. Explore Cockpit Demo Mode (zero backend required)
            </h2>
            <p className="mt-2 text-base text-[var(--muted)]">
              {IS_EXTERNAL_COCKPIT ? (
                <>
                  Launch the hosted Cockpit at{" "}
                  <a
                    href={COCKPIT_HREF}
                    target="_blank"
                    rel="noopener noreferrer"
                    className="text-[var(--accent)] hover:underline"
                  >
                    {COCKPIT_HREF}
                  </a>{" "}
                  or run <code className="font-mono text-[var(--ink)]">web/</code> locally:
                </>
              ) : (
                <>
                  Run the <code className="font-mono text-[var(--ink)]">web/</code> Simulation
                  Cockpit locally in zero-backend Demo Mode:
                </>
              )}
            </p>
            <div className="mt-4">
              <CopyCode
                code={`git clone https://github.com/mhnuk2007/finsim.git
cd finsim/web
npm install
npm run dev`}
              />
            </div>
          </div>

          <div>
            <h2 className="type-heading">
              2. Boot the local Docker Compose environment
            </h2>
            <p className="mt-2 text-base text-[var(--muted)]">
              Starts PostgreSQL 17 (<code className="font-mono">5433</code>), FinSim Platform API (
              <code className="font-mono">8080</code>), Java sample banks{" "}
              <code className="font-mono">bank-a</code> (<code className="font-mono">9001</code>)
              and <code className="font-mono">bank-b</code> (<code className="font-mono">9002</code>
              ), and Java sample ATM <code className="font-mono">atm-01</code> (
              <code className="font-mono">9005</code>):
            </p>
            <div className="mt-4">
              <CopyCode code={`docker compose up -d`} />
            </div>
          </div>

          <div>
            <h2 className="type-heading">
              3. Verify service health
            </h2>
            <div className="mt-4">
              <CopyCode
                code={`curl http://localhost:8080/actuator/health
curl http://localhost:9001/finsim/v1/institution/health
curl http://localhost:9002/finsim/v1/institution/health
curl http://localhost:9005/finsim/v1/institution/health`}
              />
            </div>
          </div>

          <div>
            <h2 className="type-heading">
              4. Execute a transfer, inject a fault, and reconcile
            </h2>
            <p className="mt-2 text-base text-[var(--muted)]">
              Use the FinSim CLI to run a transfer, add a fault rule, inspect the execution trace,
              and resolve an <code className="font-mono text-[var(--ink)]">UNKNOWN</code> outcome:
            </p>
            <div className="mt-4">
              <CopyCode
                code={`finsim transfer --help
finsim fault add --help
finsim trace --help
finsim resolve --help`}
              />
            </div>
          </div>

          <div>
            <h2 className="type-heading">
              5. Replay a declarative scenario and verify participant conformance
            </h2>
            <div className="mt-4">
              <CopyCode
                code={`finsim scenario run docs/scenarios/lost-credit-timeout-and-recovery.yaml --verify-replay
finsim verify --url http://localhost:9001`}
              />
            </div>
            <p className="mt-4 text-sm text-[var(--muted)]">
              Ready to build your own participant bank in Java, Python, Node.js, or Go? Continue to{" "}
              <Link href="/docs/contract" className="text-[var(--accent)] hover:underline">
                finsim/v1 Contract
              </Link>
              .
            </p>
          </div>
          </div>
        </div>
      </section>
    </main>
  );
}
