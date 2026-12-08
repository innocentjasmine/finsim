import type { Metadata } from "next";
import { DocsShell } from "@/components/DocsShell";
import { createPageMetadata } from "@/lib/metadata";

export const metadata: Metadata = createPageMetadata({
  title: "UNKNOWN Reconciliation (ADR 0001)",
  description:
    "Why a payment timeout does not mean a payment failed: ADR 0001 forward recovery, 409 RECONCILIATION_REQUIRED guards, and the resolution decision table.",
  path: "/docs/unknown-reconciliation",
  type: "article",
});

export default function UnknownReconciliationPage() {
  return (
    <DocsShell
      title="Why a Timeout Does Not Mean a Payment Failed"
      description="ADR 0001 defines how FinSim isolates ambiguous transfers in UNKNOWN and resolves them forward first without ever creating duplicate credits."
      sourcePath="docs/adr/0001-resolving-unknown-transfers.md"
    >
      <section>
        <h2 className="type-heading">REJECTED vs. UNKNOWN</h2>
        <p className="mt-2 text-[var(--muted)]">
          In FinSim, <code className="font-mono text-[var(--ink)]">FAILED</code> is not a transfer
          state. A transfer is marked{" "}
          <code className="font-mono text-[var(--ink)]">REJECTED</code> only when a participant
          definitively refuses a leg (or a leg never left the network). When a leg times out after
          submission, the participant may have already committed the balance change. FinSim
          therefore transitions the transfer to{" "}
          <code className="font-mono text-[var(--ink)]">UNKNOWN</code> and blocks naive caller
          retries with{" "}
          <code className="font-mono text-[var(--ink)]">409 RECONCILIATION_REQUIRED</code>.
        </p>
      </section>

      <section>
        <h2 className="type-heading">ADR 0001 resolution decision table</h2>
        <p className="mt-2 text-[var(--muted)]">
          Calling{" "}
          <code className="font-mono text-[var(--ink)]">
            POST /api/v1/transfers/&#123;id&#125;/resolve
          </code>{" "}
          queries each leg via{" "}
          <code className="font-mono text-[var(--ink)]">
            GET /finsim/v1/payments/&#123;transactionId&#125;?leg=...
          </code>{" "}
          and applies forward recovery first, backward recovery only on a definitive rejection:
        </p>

        <div className="mt-4 overflow-x-auto">
          <table className="w-full border-collapse text-sm">
            <thead>
              <tr className="border-b border-[var(--border-strong)] text-left text-[var(--muted)]">
                <th className="py-3 pr-3 font-semibold">Debit at source</th>
                <th className="py-3 pr-3 font-semibold">Credit at destination</th>
                <th className="py-3 pr-3 font-semibold">Action</th>
                <th className="py-3 font-semibold">Outcome</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[var(--border)]">
              <tr>
                <td className="py-3 pr-3 font-mono">404 not found</td>
                <td className="py-3 pr-3">Not sent</td>
                <td className="py-3 pr-3">Nothing was applied.</td>
                <td className="py-3 font-mono">REJECTED (FINSIM_TIMEOUT)</td>
              </tr>
              <tr>
                <td className="py-3 pr-3 font-mono">REJECTED</td>
                <td className="py-3 pr-3">Not sent</td>
                <td className="py-3 pr-3">Nothing was applied.</td>
                <td className="py-3 font-mono">REJECTED (source reason)</td>
              </tr>
              <tr>
                <td className="py-3 pr-3 font-mono">COMPLETED</td>
                <td className="py-3 pr-3 font-mono">COMPLETED</td>
                <td className="py-3 pr-3">Original response was lost after commit.</td>
                <td className="py-3 font-mono text-[var(--emerald)]">COMPLETED</td>
              </tr>
              <tr>
                <td className="py-3 pr-3 font-mono">COMPLETED</td>
                <td className="py-3 pr-3 font-mono">404 not found</td>
                <td className="py-3 pr-3">
                  Re-send CREDIT once with same Idempotency-Key (<code className="font-mono">RETRY_CREDIT</code>).
                </td>
                <td className="py-3 font-mono">Re-evaluate</td>
              </tr>
              <tr>
                <td className="py-3 pr-3 font-mono">COMPLETED</td>
                <td className="py-3 pr-3 font-mono">REJECTED</td>
                <td className="py-3 pr-3">
                  Issue reversal credit to source (<code className="font-mono">REVERSE_DEBIT</code>).
                </td>
                <td className="py-3 font-mono">REJECTED (after reversal)</td>
              </tr>
              <tr>
                <td className="py-3 pr-3 font-mono">COMPLETED</td>
                <td className="py-3 pr-3 font-mono">ACCEPTED</td>
                <td className="py-3 pr-3">Destination is still processing.</td>
                <td className="py-3 font-mono text-[var(--amber)]">Stays UNKNOWN</td>
              </tr>
              <tr>
                <td className="py-3 pr-3">Query times out</td>
                <td className="py-3 pr-3">Any</td>
                <td className="py-3 pr-3">Cannot decide without evidence.</td>
                <td className="py-3 font-mono text-[var(--amber)]">Stays UNKNOWN</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <section>
        <h2 className="type-heading">Reversals and needsManualReview</h2>
        <p className="mt-2 text-[var(--muted)]">
          A debit reversal is a new <code className="font-mono">CREDIT</code> leg sent to the
          source institution with transaction ID{" "}
          <code className="font-mono">&lt;transactionId&gt;-rev</code>, derived idempotency key{" "}
          <code className="font-mono">&lt;transactionId&gt;-rev</code> (staying within the 128-character key limit), and{" "}
          <code className="font-mono">reversalOf</code>. If the source institution rejects the
          reversal itself, FinSim keeps the transfer in{" "}
          <code className="font-mono">UNKNOWN</code> and flags{" "}
          <code className="font-mono">needsManualReview: true</code> rather than silently accepting
          an inconsistent state.
        </p>
      </section>
    </DocsShell>
  );
}
