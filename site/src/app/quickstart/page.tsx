import type { Metadata } from "next";
import Link from "next/link";
import { CopyCode } from "@/components/CopyCode";
import { createPageMetadata } from "@/lib/metadata";
import { DEMO_HREF, IS_EXTERNAL_COCKPIT, REPO_BLOB } from "@/lib/site-config";
import {
  balanceCommands, faultCommand, resolveCommands, scenarioCommand, transferCommand,
} from "@/lib/tutorial";

export const metadata: Metadata = createPageMetadata({
  title: "Quickstart Guide",
  description: "Resolve a lost credit reply in Demo Mode, replay a local scenario or trace a transfer between two Java banks.",
  path: "/quickstart",
});

const link = "text-[var(--accent)] underline underline-offset-4";
const paths = [
  ["demo", "Browser demo", "No install"],
  ["scenario", "Offline replay", "Git and JDK 21"],
  ["local", "Local banks", "Git, JDK 21 and Docker Compose"],
] as const;

export default function QuickstartPage() {
  return (
    <main className="pt-[68px]">
      <div className="max-w-[960px] mx-auto px-6 py-14 space-y-12 leading-relaxed [overflow-wrap:anywhere]">
        <header>
          <h1 className="text-[clamp(2rem,4vw,3.5rem)] font-bold tracking-tight leading-tight">
            Trace a $50 payment when the bank’s reply is lost
          </h1>
          <p className="mt-5 max-w-[70ch]">
            The recipient has the money. The switch has no confirmation. Choose one way to
            check the outcome without sending a second payment. All balances are synthetic.
          </p>
          <nav aria-label="Choose an environment" className="mt-7 grid gap-3 sm:grid-cols-3">
            {paths.map(([id, name, tools]) => (
              <a key={id} href={`#${id}`} className="border border-[var(--border-strong)] rounded-md p-4 hover:border-[var(--accent)]">
                <strong className="block text-[var(--accent)]">{name} ↓</strong>
                <span className="text-sm text-[var(--muted)]">{tools}</span>
              </a>
            ))}
          </nav>
        </header>

        <section id="demo" className="scroll-mt-24 space-y-4">
          <h2 className="type-heading">Browser demo</h2>
          {!IS_EXTERNAL_COCKPIT && (
            <p>For this local site, start the Cockpit in a separate terminal from the repository root.</p>
          )}
          {!IS_EXTERNAL_COCKPIT && <CopyCode code={"cd web\nnpm ci\nnpm run dev"} />}
          <a className="inline-block rounded-md px-5 py-3 bg-[var(--accent)] text-[var(--accent-ink)] font-semibold" href={DEMO_HREF}>
            Open Demo Mode →
          </a>
          <ol className="list-decimal pl-6 space-y-2">
            <li>Check that the header says Demo Mode. Start in a fresh tab with no custom rules. A preset does not run while another rule targets bank-a or bank-b.</li>
            <li>Choose <strong>Lost Ack After Processing ($50)</strong>, read what it will do and choose <strong>Run Preset</strong> once. Look for UNKNOWN in the transfer details.</li>
            <li>Check the balances. ACC-1 at bank-a moves from $1,000 to $950. ACC-2 at bank-b moves from $500 to $550.</li>
            <li>Choose <strong>Resolve Transfer</strong>. The trace confirms the existing credit. The state becomes COMPLETED and the recipient still has $550.</li>
          </ol>
          <p>Demo history belongs to this tab. For a repeatable offline run, use the fixture below.</p>
          <p>
            To see what happens when the sender loses its reply, start a fresh tab and follow the{" "}
            <Link className={link} href="/docs/unknown-reconciliation#lost-debit">$100 debit exercise</Link>.
          </p>
        </section>

        <section id="setup" className="scroll-mt-24 space-y-4 border-t border-[var(--border)] pt-8">
          <h2 className="type-heading">Prepare the CLI for either local path</h2>
          <p>Clone once, or start in your existing checkout. Run all remaining commands in the repository root in the same terminal. The first build downloads dependencies.</p>
          <CopyCode code={"git clone https://github.com/mhnuk2007/finsim.git\ncd finsim"} />
          <h3 className="font-semibold">Bash</h3>
          <CopyCode code={'./gradlew :finsim-cli:installDist\nexport PATH="$PWD/finsim-cli/build/install/finsim/bin:$PATH"\nfinsim --version'} />
          <h3 className="font-semibold">PowerShell</h3>
          <CopyCode code={'.\\gradlew.bat :finsim-cli:installDist\nSet-Alias finsim "$PWD\\finsim-cli\\build\\install\\finsim\\bin\\finsim.bat"\nfinsim --version'} />
        </section>

        <section id="scenario" className="scroll-mt-24 space-y-4">
          <h2 className="type-heading">Offline replay</h2>
          <p>After <a href="#setup" className={link}>CLI setup</a>, run the Java scenario in memory. No running server is needed.</p>
          <CopyCode code={scenarioCommand} />
          <p>The <a href={`${REPO_BLOB}/docs/scenarios/lost-credit-timeout-and-recovery.yaml`} className={link}>fixture</a> starts with $500 and $100. Expect UNKNOWN, then COMPLETED, final balances of $450 and $150, and a passing replay comparison.</p>
        </section>

        <section id="local" className="scroll-mt-24 space-y-4 border-t border-[var(--border)] pt-8">
          <h2 className="type-heading">Local banks with Docker Compose</h2>
          <p>After <a href="#setup" className={link}>CLI setup</a>, use a clean, private sandbox. Leave FINSIM_URL unset so the CLI uses localhost:8080. Wait for the API and both banks to report UP.</p>
          <CopyCode code={"docker compose up -d --wait\ndocker compose ps\ncurl http://localhost:8080/actuator/health\ncurl http://localhost:9001/finsim/v1/institution/health\ncurl http://localhost:9002/finsim/v1/institution/health"} />
          <p>Check that no competing faults are active.</p>
          <CopyCode code="finsim fault list" />
          <p>Register a single lost credit reply and send once. Save the transactionId from the UNKNOWN result.</p>
          <CopyCode code={`${faultCommand}\n${transferCommand}`} />
          <p>Set the ID in your shell, then run the three commands below. The first trace should contain the timeout.</p>
          <h3 className="font-semibold">Bash</h3>
          <CopyCode code={'read -r -p "Transaction ID? " tx'} />
          <h3 className="font-semibold">PowerShell</h3>
          <CopyCode code={'$tx = Read-Host "Transaction ID"'} />
          <h3 className="font-semibold">Both shells</h3>
          <CopyCode code={resolveCommands} />
          <p>Look for the status lookup and COMPLETED. On freshly started Java banks, the sender moves from $1,000 to $950 and the recipient from $100 to $150. Check both directly.</p>
          <CopyCode code={balanceCommands} />
          <p>The rule expires after one match. If the result stays UNKNOWN, inspect the <Link href="/docs/unknown-reconciliation" className={link}>decision table</Link> before retrying.</p>
          <h3 className="font-semibold">Send the same payment again</h3>
          <p>Repeat the transfer command with its key. FinSim finds the first payment and returns the same transactionId, now COMPLETED. The banks are not called. The balances stay at $950 and $150. A transfer that is still UNKNOWN refuses its key with <code>409 RECONCILIATION_REQUIRED</code>.</p>
          <CopyCode code={`${transferCommand}\n${balanceCommands}`} />
          <h3 className="font-semibold">Reset for another run</h3>
          <p>The key belongs to the first payment, so start another run from an empty stack. This deletes the local FinSim database and every payment in it. The sample banks hold balances in memory and return to $1,000 and $100.</p>
          <CopyCode code={`docker compose down --volumes\ndocker compose up -d --wait\n${balanceCommands}`} />
          <p>To stop the stack and keep the database, use <code>docker compose down</code>.</p>
          <p>Continue with the <Link className={link} href="/docs/fault-injection">fault guide</Link>, <Link className={link} href="/docs/contract">participant contract</Link> or <a className={link} href={`${REPO_BLOB}/docs/quickstart.md`}>full setup and troubleshooting guide</a>.</p>
        </section>
      </div>
    </main>
  );
}
