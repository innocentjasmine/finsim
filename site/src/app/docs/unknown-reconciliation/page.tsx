import type { Metadata } from "next";
import { DEMO_HREF, REPO_BLOB, REPO_ISSUES } from "@/lib/site-config";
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
      description="Use participant status and account balances to decide whether a transfer needs a credit, a reversal or more evidence."
      sourcePath="docs/adr/0001-resolving-unknown-transfers.md"
    >
      <section>
        <h2 className="type-heading">REJECTED vs. UNKNOWN</h2>
        <p className="mt-2 text-[var(--muted)]">
          A routing failure can reject a transfer before a bank receives it. A timeout leaves the
          outcome uncertain because a bank can apply the payment and lose its reply. FinSim marks
          that transfer{" "}
          <code className="font-mono text-[var(--ink)]">UNKNOWN</code> and blocks identical same-key
          retries with{" "}
          <code className="font-mono text-[var(--ink)]">409 RECONCILIATION_REQUIRED</code>.
        </p>
      </section>

      <section className="space-y-3">
        <h2 className="type-heading">Read the trace before acting</h2>
        <p>Save the transaction ID. For an uncertain debit, check the sender first. For a confirmed debit with a missing credit reply, check the recipient. Resolve uses the existing transfer. A new key can start a separate payment.</p>
        <p>Try the <a className="underline" href="/quickstart#demo">lost credit exercise</a>. Expect UNKNOWN, then a successful status lookup and COMPLETED. The recipient balance stays at $550 after resolution in a fresh Demo tab.</p>
        <p>
          A missing leg must return <code>404 LEG_NOT_FOUND</code> with a nonblank error message.
          Empty, malformed, or mismatched payment leg replies leave the transfer{" "}
          <code>UNKNOWN</code> without issuing another debit, credit, or reversal (
          <a className="underline" href={`${REPO_ISSUES}/305`}>#305</a> /{" "}
          <a className="underline" href={`${REPO_BLOB}/docs/contract-v1.md`}>contract-v1.md</a>).
        </p>
      </section>

      <section id="lost-debit" className="scroll-mt-24 space-y-4">
        <h2 className="type-heading">Try a lost debit reply in Demo Mode</h2>
        <p>
          Start a fresh <a className="underline" href={DEMO_HREF}>Demo Workbench</a> on
          <strong> sandbox</strong>. This exercise uses the standard $100 transfer. The $50 preset
          targets the credit leg and sends immediately.
        </p>
        <ol className="list-decimal space-y-3 pl-5">
          <li>
            In <strong>Fault Rules</strong>, select <code>bank-a</code>, <code>TIMEOUT</code>,
            stage <code>DEBIT</code> and behavior <code>RESPONSE_LOST_AFTER_PROCESSING</code>.
            Set Times and Probability to 1, then choose <strong>Inject Fault Rule</strong>.
          </li>
          <li>
            In <strong>Workbench</strong>, send $100 from <code>bank-a:ACC-1</code> to{" "}
            <code>bank-b:ACC-2</code> with <strong>Send Transfer</strong>. Look for{" "}
            <code>UNKNOWN</code>. The sender has $900 and the recipient still has $500.
          </li>
          <li>
            Choose <strong>Resolve Transfer</strong> once. The source confirms the debit.
            The destination reports a missing credit, so FinSim sends it once. Check for{" "}
            <code>COMPLETED</code> and balances of $900 and $600.
          </li>
        </ol>
        <p>
          Repeat in a fresh tab with <code>BEFORE_PROCESSING</code>. The source reports a missing
          debit. Resolution ends in <code>REJECTED</code> with <code>FINSIM_TIMEOUT</code> and the
          original $1,000 and $500 balances. Both runs conserve $1,500. Only one pays the recipient.
        </p>
        <a className="inline-block underline" href={`${REPO_BLOB}/docs/quickstart.md#recovery-cases`}>
          Compare all four timeout cases
        </a>
      </section>

      <section>
        <h2 className="type-heading">ADR 0001 resolution decision table</h2>
        <p className="mt-2 text-[var(--muted)]">
          Calling{" "}
          <code className="font-mono text-[var(--ink)]">
            POST /api/v1/transfers/&#123;transactionId&#125;/resolve
          </code>{" "}
          queries each leg via{" "}
          <code className="font-mono text-[var(--ink)]">
            GET /finsim/v1/payments/&#123;transactionId&#125;?leg=...
          </code>{" "}
          and checks the evidence before retrying or compensating. If a reversal is already pending, continue that reversal and never dispatch a fresh destination credit.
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
              <tr id="missing-debit" className="scroll-mt-24">
                <td className="py-3 pr-3 font-mono">404 not found</td>
                <td className="py-3 pr-3">Not sent</td>
                <td className="py-3 pr-3">Nothing was applied.</td>
                <td className="py-3 font-mono">REJECTED (FINSIM_TIMEOUT)</td>
              </tr>
              <tr id="rejected-debit" className="scroll-mt-24">
                <td className="py-3 pr-3 font-mono">REJECTED</td>
                <td className="py-3 pr-3">Not sent</td>
                <td className="py-3 pr-3">Nothing was applied.</td>
                <td className="py-3 font-mono">REJECTED (source reason)</td>
              </tr>
              <tr id="confirmed-credit" className="scroll-mt-24">
                <td className="py-3 pr-3 font-mono">COMPLETED</td>
                <td className="py-3 pr-3 font-mono">COMPLETED</td>
                <td className="py-3 pr-3">Original response was lost after commit.</td>
                <td className="py-3 font-mono text-[var(--emerald)]">COMPLETED</td>
              </tr>
              <tr id="missing-credit" className="scroll-mt-24">
                <td className="py-3 pr-3 font-mono">COMPLETED</td>
                <td className="py-3 pr-3 font-mono">404 not found</td>
                <td className="py-3 pr-3">
                  Send CREDIT once with the stable leg key <code>&lt;transactionId&gt;-credit</code>.
                </td>
                <td className="py-3 font-mono">Re-evaluate</td>
              </tr>
              <tr id="rejected-credit" className="scroll-mt-24">
                <td className="py-3 pr-3 font-mono">COMPLETED</td>
                <td className="py-3 pr-3 font-mono">REJECTED</td>
                <td className="py-3 pr-3">
                  Issue reversal credit to source (<code className="font-mono">REVERSE_DEBIT</code>).
                </td>
                <td className="py-3 font-mono">REJECTED (after reversal)</td>
              </tr>
              <tr id="pending-credit" className="scroll-mt-24">
                <td className="py-3 pr-3 font-mono">COMPLETED</td>
                <td className="py-3 pr-3 font-mono">ACCEPTED</td>
                <td className="py-3 pr-3">Destination is still processing.</td>
                <td className="py-3 font-mono text-[var(--amber)]">Stays UNKNOWN</td>
              </tr>
              <tr id="timeout" className="scroll-mt-24">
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
          <code className="font-mono">needsManualReview: true</code>.
        </p>
        <p className="mt-3">
          While <code>REVERSE_DEBIT</code> is pending, Resolve checks the reversal at the source.
          A completed reversal closes the original transfer as <code>REJECTED</code> without a
          second refund. A recorded rejection keeps the transfer under manual review. Preserve the
          transaction ID and trace for investigation.
        </p>
      </section>
    </DocsShell>
  );
}
