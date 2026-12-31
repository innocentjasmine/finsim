import type { Metadata } from "next";
import { CopyCode } from "@/components/CopyCode";
import { DocsShell } from "@/components/DocsShell";
import { createPageMetadata } from "@/lib/metadata";
import { REPO_BLOB } from "@/lib/site-config";

export const metadata: Metadata = createPageMetadata({
  title: "finsim/v1 Participant Contract",
  description:
    "Normative HTTP/JSON guide for the four finsim/v1 participant endpoints, Idempotency-Key enforcement, decimal money format, and finsim verify conformance.",
  path: "/docs/contract",
  type: "article",
});

export default function ContractDocsPage() {
  return (
    <DocsShell
      title="finsim/v1 Participant Contract"
      description="Language-independent HTTP/JSON specification for connecting external banks and financial services to a FinSim network."
      sourcePath="contract/finsim-v1.openapi.yaml"
    >
      <section>
        <h2 className="type-heading">Four required participant endpoints</h2>
        <div className="mt-4 overflow-x-auto">
          <table className="w-full border-collapse text-sm">
            <thead>
              <tr className="border-b border-[var(--border-strong)] text-left text-[var(--muted)]">
                <th className="py-3 pr-4 font-semibold">Method &amp; Path</th>
                <th className="py-3 font-semibold">Purpose</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[var(--border)]">
              <tr>
                <td className="py-3 pr-4 font-mono">GET /finsim/v1/institution/health</td>
                <td className="py-3">Reports liveness and synthetic institution metadata.</td>
              </tr>
              <tr>
                <td className="py-3 pr-4 font-mono">GET /finsim/v1/institution/capabilities</td>
                <td className="py-3">
                  Declares supported participant capabilities (such as{" "}
                  <code className="font-mono">ACCOUNT_DEBIT</code>,{" "}
                  <code className="font-mono">ACCOUNT_CREDIT</code>, and{" "}
                  <code className="font-mono">STATUS_QUERY</code>).
                </td>
              </tr>
              <tr>
                <td className="py-3 pr-4 font-mono">POST /finsim/v1/payments</td>
                <td className="py-3">
                  Applies a <code className="font-mono">DEBIT</code> or{" "}
                  <code className="font-mono">CREDIT</code> leg (or reversal credit with{" "}
                  <code className="font-mono">reversalOf</code>) idempotently using{" "}
                  <code className="font-mono">Idempotency-Key</code>.
                </td>
              </tr>
              <tr>
                <td className="py-3 pr-4 font-mono">
                  GET /finsim/v1/payments/&#123;transactionId&#125;?leg=DEBIT|CREDIT
                </td>
                <td className="py-3">
                  Reports ACCEPTED, COMPLETED or REJECTED for one leg (404 if never seen)
                  during ADR 0001 reconciliation.
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <section>
        <h2 className="type-heading">Core contract invariants</h2>
        <ul className="mt-3 list-disc pl-5 space-y-2 text-[var(--muted)]">
          <li>
            <strong className="text-[var(--ink)]">Idempotency-Key:</strong> Re-sending the same key
            with the same body must return the original outcome without applying a second ledger
            effect.
          </li>
          <li>
            <strong className="text-[var(--ink)]">Exact decimal money:</strong> Monetary amounts are
            serialized as decimal strings with up to eight fractional digits.
          </li>
          <li>
            <strong className="text-[var(--ink)]">ReasonCode vs. ApiErrorCode:</strong> Domain
            payment rejections use standardized ISO 20022 reason codes (such as{" "}
            <code className="font-mono">AC01</code>, <code className="font-mono">AC04</code>,{" "}
            <code className="font-mono">AM02</code>, <code className="font-mono">AM04</code>,{" "}
            <code className="font-mono">DUPL</code> and <code className="font-mono">MS03</code>) or FinSim codes such as{" "}
            <code className="font-mono">FINSIM_TIMEOUT</code>, separate from transport-level API
            error codes.
          </li>
          <li>
            <strong className="text-[var(--ink)]">Synthetic provenance:</strong> Every simulated
            institution, account, and balance carries{" "}
            <code className="font-mono">&quot;provenance&quot;: &quot;SYNTHETIC&quot;</code>.
          </li>
        </ul>
      </section>

      <section>
        <h2 className="type-heading">Verify conformance with the CLI</h2>
        <p>After <a className="underline" href="/quickstart#setup">installing the CLI</a>, start the Java sample bank on port 9001.</p>
        <p className="mt-2 text-[var(--muted)]">
          Run the eight-phase CLI suite against a disposable local bank. The probes submit synthetic payments and can change sample balances. The authoritative schema
          remains{" "}
          <a
            href={`${REPO_BLOB}/contract/finsim-v1.openapi.yaml`}
            target="_blank"
            rel="noopener noreferrer"
            className="font-mono text-[var(--accent)] underline"
          >
            contract/finsim-v1.openapi.yaml
          </a>
          .
        </p>
        <div className="mt-4">
          <CopyCode code={`finsim verify --url http://localhost:9001`} />
        </div>
      </section>
    </DocsShell>
  );
}
