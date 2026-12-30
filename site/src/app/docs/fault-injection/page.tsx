import type { Metadata } from "next";
import Link from "next/link";
import { CopyCode } from "@/components/CopyCode";
import { DocsShell } from "@/components/DocsShell";
import { createPageMetadata } from "@/lib/metadata";
import { REPO_BLOB } from "@/lib/site-config";
import { faultCommand, scenarioCommand } from "@/lib/tutorial";
import example from "@/lib/payment-example.json";

export const metadata: Metadata = createPageMetadata({
  title: "Fault Injection & Scenario Replay",
  description: "Compare two credit timeouts, configure stage and behavior by API or CLI, and replay a local fixture.",
  path: "/docs/fault-injection",
  type: "article",
});

const link = "text-[var(--accent)] underline underline-offset-4";
const rule = example.fault;
const scenario = "docs/scenarios/lost-credit-timeout-and-recovery.yaml";

export default function FaultInjectionDocsPage() {
  return (
    <DocsShell
      title="What happens when a credit times out?"
      description="A bank can credit an account and lose its reply. The switch sees the same timeout as a request that never arrived. A status query tells the two cases apart."
      sourcePath={scenario}
    >
      <section className="space-y-3">
        <h2 className="type-heading">Two ways to reach UNKNOWN</h2>
        <p>
          On a fresh local stack, use Send Transfer to send $50 yourself from bank-a / ACC-1 to bank-b / ACC-2;
          that $50 is this exercise&apos;s transfer amount, not a $50 chaos preset. The Java recipient starts
          with $100. Each row is a separate experiment with a one-use CREDIT timeout.
        </p>
        <div className="overflow-x-auto">
          <table className="text-sm text-left w-full">
            <thead><tr>{["Behavior", "Before Resolve", "Bank reply", "After Resolve"].map(title =>
              <th key={title} className="py-3 pr-4">{title}</th>)}</tr></thead>
            <tbody>
              <tr className="border-y border-[var(--border)]">
                <td className="py-3 pr-4 font-mono [overflow-wrap:anywhere]">BEFORE_PROCESSING</td>
                <td>$100</td><td className="pr-4">404, leg absent</td><td>Send the credit once → $150</td>
              </tr>
              <tr>
                <td className="py-3 pr-4 font-mono [overflow-wrap:anywhere]">RESPONSE_LOST_AFTER_PROCESSING</td>
                <td>$150</td><td className="pr-4">COMPLETED</td><td>Confirm the existing credit → $150</td>
              </tr>
            </tbody>
          </table>
        </div>
        <p>
          In both cases the expected result is exactly 1 credit to ACC-2: Resolve sends the missing credit in
          the first case and confirms the existing credit in the second, so the recipient ends at $150 either
          way. The resolution trace is FAULT_INJECTED → UNKNOWN → status lookup → COMPLETED.
        </p>
        <p>
          To compare a lost request with a lost reply at the sender, follow the{" "}
          <Link className={link} href="/docs/unknown-reconciliation#lost-debit">Demo debit exercise</Link>.
          It uses a different amount and starting balances.
        </p>
        <p>
          The optional stage selects the leg. The API accepts 10 stages: DEBIT, DEBIT_SOURCE, CREDIT,
          CREDIT_DESTINATION, RESOLVE_CREDIT, REVERSAL, RESOLVE_REVERSAL, ATM_DISPENSE, QUERY_DISPENSE and
          COMPENSATE_UNFULFILLED. Leave stage out to match any stage. The seven transfer stages exposed in
          Cockpit and the CLI are DEBIT, DEBIT_SOURCE, CREDIT, CREDIT_DESTINATION, RESOLVE_CREDIT, REVERSAL
          and RESOLVE_REVERSAL; ATM_DISPENSE, QUERY_DISPENSE and COMPENSATE_UNFULFILLED are API/scenario
          stages. Matching is by canonical stage: DEBIT also matches DEBIT_SOURCE; CREDIT also matches
          CREDIT_DESTINATION, RESOLVE_CREDIT and COMPENSATE_UNFULFILLED; and REVERSAL also matches
          RESOLVE_REVERSAL. ATM_DISPENSE and QUERY_DISPENSE match only themselves.
        </p>
        <p>
          The API, CLI, Cockpit (including Demo Mode) and scenario files support both timeout behaviors.
          behavior defaults to BEFORE_PROCESSING. Only RESPONSE_LOST_AFTER_PROCESSING is restricted to
          TIMEOUT; BEFORE_PROCESSING is the default and is also accepted for DELAY and DUPLICATE_DELIVERY.
        </p>
        <p>
          In a rule, target is the institution, type is the fault, delayMs sets the DELAY latency in
          milliseconds, times caps how many matching calls use the rule, probability is the chance from 0
          to 1 (default 1), and seed makes a probabilistic rule reproducible. The examples below use times
          1, so only the first matching credit is affected.
        </p>
        <p>DELAY adds latency (see delayMs above) and DUPLICATE_DELIVERY repeats a leg with its original key.</p>
      </section>
      <section className="space-y-4" id="local-rule">
        <h2 className="type-heading">Register one rule locally</h2>
        <p>
          Use a private <Link className={link} href="/quickstart#local">local sandbox</Link> with no competing rules.
          Pick one of the CLI, HTTP or Cockpit options. Registering more than one creates separate rules.
        </p>
        <h3 className="font-semibold">CLI</h3>
        <CopyCode code={faultCommand} />
        <h3 className="font-semibold">HTTP via Bash</h3>
        <CopyCode code={`curl -i http://localhost:8080/api/v1/faults -H 'Content-Type: application/json' -d '${JSON.stringify(rule, null, 2)}'`} />
        <p>
          For the CLI and HTTP options above, expect 201 and a generated faultId. Register the rule before
          sending the transfer. A match uses the one remaining trigger. If you cancel, use{" "}
          <code>finsim fault list</code> and remove only your unused rule with{" "}
          <code>finsim fault remove &lt;faultId&gt;</code>.
        </p>
        <p>
          Hosted fault changes can return 403 ADMIN_DISABLED. Use Demo Mode or local Compose for this
          exercise. The CLI sends an admin token only when you set the global <code>--admin-token</code>{" "}
          option or the <code>FINSIM_ADMIN_TOKEN</code> environment variable.
        </p>
        <h3 className="font-semibold">Cockpit / Demo</h3>
        <p>
          Open Fault Rules and set Target Institution to bank-b, Fault Type to TIMEOUT, Workflow Stage
          (optional) to CREDIT, Delivery Behavior to RESPONSE_LOST_AFTER_PROCESSING, and
          Times (optional) and Probability (0–1) to 1. Choose Inject Fault Rule, then go to the Workbench, set the amount to
          $50, and choose Send Transfer yourself (rather than a $50 chaos preset). Expect UNKNOWN even
          though bank-b has already credited ACC-2; Resolve Transfer confirms that existing credit instead of
          sending another one, so there is still exactly 1 credit. In Demo Mode the rule stays in your
          browser, and the Demo defaults differ from the local Java stack: the sender starts at $1000 and
          the recipient at $500, so a $50 lost-reply credit leaves the recipient at $550 before and after
          Resolve Transfer.
        </p>
      </section>
      <section className="space-y-4">
        <h2 className="type-heading">Replay without a server</h2>
        <p>The <a className={link} href={`${REPO_BLOB}/${scenario}`}>complete fixture</a> declares this equivalent rule under faultRules. Its ID belongs to the scenario.</p>
        <CopyCode code={`faultRules:
  - id: fault-timeout-bank-b-credit
    target: ${rule.target}
    type: ${rule.type}
    stage: ${rule.stage}
    behavior: ${rule.behavior}
    times: ${rule.times}`} />
        <CopyCode code={scenarioCommand} />
        <p>
          Run from the repository root after <Link className={link} href="/quickstart#setup">CLI setup</Link>.
          This checks the isolated Java runs against the fixture and each other. Expect $450 and $150.
          Live execution uses independent bank state and cannot be combined with --verify-replay or ADVANCE_TIME.
        </p>
        <p>
          For repeatable tests, keep the seed, engine, rule order and initial balances fixed.
          Review the <Link className={link} href="/docs/unknown-reconciliation">recovery decisions</Link> and{" "}
          <a className={link} href={`${REPO_BLOB}/docs/known-limitations.md`}>current limitations</a>.
        </p>
      </section>
    </DocsShell>
  );
}
