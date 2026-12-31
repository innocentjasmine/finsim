# Contributing to FinSim

Thanks for your interest. FinSim is a young project, so early contributions have an outsized effect. This guide keeps the process light.

## Ways to contribute

- **Try it and report what broke.** A clear bug report with steps is valuable.
- **Write a sample institution** in a language we don't have yet (Rust, .NET, Ruby, Elixir...). Java (`samples/bank-java`), Python (`samples/bank-python`), Node.js/TypeScript (`samples/bank-node`), and Go (`samples/bank-go`) are already built.
- **Add a fault type** (for example slow response, partial failure, malformed response).
- **Pick up a roadmap item** labeled `help wanted`.
- **Improve docs**: quickstart gaps, unclear contract text, typos.

## Getting set up

Prerequisites: Java 21, Docker and Docker Compose, Node.js 20+ (for the Node sample and `web/` Cockpit), Python 3.11+ (for the Python sample), Go 1.22+ (for the Go sample).

```bash
git clone https://github.com/mhnuk2007/finsim.git
cd finsim
./gradlew build                                   # build and unit tests
docker compose up -d                             # run the default local network
./gradlew test                                    # tests only
```

If any of these fail on a clean machine, that is a bug. Please open an issue.

## Making a change

1. **Find or open an issue.** Comment on any open issue labeled `good first issue` or `help wanted` stating you'd like to work on it, and a maintainer will assign it to you.
2. **10-day community reservation window:** To welcome community contributors while maintaining steady project velocity, open issues are reserved for community members for **10 days**. If an issue remains unclaimed after 10 days (or if an assigned contributor goes silent without an update), maintainers will step in to implement and resolve it. Need extra time? Just post a brief progress comment on the issue thread!
3. **Fork, branch, and make your change.** Keep pull requests focused: one concern per PR.
4. **Add tests.** Bug fixes need a test that fails without the fix. Anything touching payments, idempotency, or state transitions needs a property-based or scenario test that proves no duplicate or lost financial effect.
5. **Sign off your commits** with `git commit -s` (see DCO below).
6. **Open a pull request** and fill in the template. CI must pass.

## Developer Certificate of Origin (DCO)

We do not require a CLA. Instead, every commit must carry a `Signed-off-by: Your Name <you@example.com>` line, added by `git commit -s`. This certifies that you wrote the change or have the right to submit it under the project license (Apache 2.0). The full text is at <https://developercertificate.org>.

## Local verification

CI runs formatting, the Gradle build and tests, pull-request DCO checks, Spectral OpenAPI linting, Cockpit checks, documentation checks and participant conformance checks. The local verification scripts run formatting, Gradle tests, DCO checks, Spectral when `npx` is available, and Web checks when `npm` is available. They do not run the full Gradle build, the conditional Web Docker image build, or the participant conformance workflow.

```bash
# Linux/macOS/Git Bash
bash scripts/verify.sh

# Windows PowerShell
.\scripts\verify.ps1

# DCO-signed commit
git commit -s -m "Add feature"
```

The scripts run these checks in order:

1. **Formatting** — `./gradlew spotlessCheck` (or `.\gradlew.bat spotlessCheck` on Windows). If it fails, fix formatting with `./gradlew spotlessApply` and re-run.
2. **Tests** — `./gradlew test`. If tests fail, inspect the Gradle test output to find the failing test; do not hide or skip it.
3. **DCO sign-off** — checks every commit in the selected base-to-`HEAD` range, including merge commits. The scripts prefer `upstream/<target>`, then `origin/<target>`, then the local target branch when `GITHUB_BASE_REF` is set; otherwise they try `upstream/main`, `origin/main`, and local `main`. Set `FINSIM_BASE_REF` to override the base. If no usable base is found, they warn and check all commits reachable from `HEAD`. Shallow clones always warn that DCO coverage is limited to locally fetched history. Invalid explicit bases and Git enumeration errors fail verification. An empty comparison range passes with a clear message.
4. **Spectral** — runs the same OpenAPI lint command as CI against `contract/finsim-v1.openapi.yaml`. It is skipped with a notice only when `npx` is unavailable; execution or lint failures stop verification.
5. **Web Simulation Cockpit (`web/`)** — when `npm` is available, runs `npm run typecheck`, `npm run test`, and `npm run build` in `web/` (skipped with a notice if npm is unavailable).

A failing check stops the script with a non-zero exit code and a message saying what to do next.

### Payment recovery tests

For idempotency changes, run the [replay property](finsim-api/src/test/java/io/github/mhnuk2007/finsim/TransferReplayPropertyTest.java) and the HTTP workflow tests with JDK 21 and Docker.

```bash
./gradlew :finsim-api:test --tests '*TransferReplayPropertyTest' --tests '*TransferWorkflowTests'
```

Each jqwik example starts a fresh simulation run and submits a payment through `TransferService`. Equivalent amount strings must replay the original ID. Changed payloads must conflict. After each attempt, the test checks both settled balances, the outbound legs and the persisted settlement postings. To reproduce a failure, copy the reported seed into `@Property(seed = "...")` locally and rerun the test.

The [shared ADR 0001 fixture](contract/fixtures/adr0001-unknown-recovery-cases.json) covers a lost request and a lost reply on each leg. For recovery changes, compare the initial `UNKNOWN` state, ordered status queries, pending action, terminal state, per-leg effects and individual balances after replay. Use the [expected results](docs/quickstart.md#recovery-cases) when checking the Workbench.

Run from the repository root with JDK 21, Docker for the Spring Boot integration tests and Node.js 22. On Windows use `.\gradlew.bat` in place of `./gradlew`.

```bash
./gradlew :finsim-sim:test --tests '*Adr0001FourCaseRecoveryFixtureTest'
./gradlew :finsim-api:test --tests '*Adr0001StubBankRecoveryIntegrationTests'
npm --prefix web ci
npm --prefix web run test -- src/mocks/demoEngine.test.ts src/features/workbench/demoLostDebitFlow.test.tsx
```

### Local payment load tests

Run `bash scripts/payment-load.sh smoke` for the opt-in transfer, recovery and capture checks. See the [local payment load guide](docs/architecture/payment-load.md) for PostgreSQL 17 prerequisites, baseline results and the full measurement profile.

Run `bash scripts/payment-load.sh smoke faults` with the same prerequisites for the [fault-rule query and retry profile](docs/architecture/fault-load.md).

### Documentation and website changes

For an endpoint change, update the [OpenAPI contract](contract/finsim-v1.openapi.yaml) and [API catalogue](docs/api-catalogue.md) together. `ResponseContractTests` checks real responses against the contract and against [the captured ones](contract/fixtures/api-responses.json) that the Cockpit's types are compiled with. When a body changes on purpose, copy over the file that the failed test names. Mark proposed routes separately. For a new feature, identify which of HTTP, CLI, Cockpit Live and Demo actually support it in the [roadmap](site/src/app/roadmap/page.tsx). Keep Demo, sample bank and offline opening balances distinct in the [quickstart](docs/quickstart.md).

Whenever you add a new document or ADR under `docs/`, add it to [docs/README.md](docs/README.md) in the same PR (enforced by `scripts/check-docs.py`). Follow the [site verification steps](site/README.md#verification) to build the static export and run `python scripts/check-docs.py`. Include the checks you ran in the PR. For known differences between modes, link the relevant [Milestone 2 issue](https://github.com/mhnuk2007/finsim/issues/300) from [known limitations](docs/known-limitations.md).

### Optional pre-commit hook

A lightweight pre-commit hook is available in `.githooks/pre-commit`. It runs only the Spotless formatting check before each commit — it does not validate the DCO sign-off, because the commit message does not exist yet at pre-commit time. It is optional and off by default.

```bash
# Enable the hook
git config core.hooksPath .githooks

# Disable the hook
git config --unset core.hooksPath
```

## When you need an ADR

An **Architecture Decision Record** (in `docs/adr/`) is required for changes to:

- the `finsim/v1` contract (endpoints, fields, error codes, semantics),
- payment or other state machines (states or allowed transitions),
- module boundaries,
- any rule listed under "Locked rules" in `docs/roadmap.md`.

Copy `docs/adr/0000-template.md`, describe the context, the decision, and the alternatives you rejected, and open it as a PR. Everything else needs tests and a clear description, not an ADR.

## Code standards

- Java 21, Spring Boot. Formatting is enforced by the build (run `./gradlew spotlessApply`).
- Module boundaries are checked by ArchUnit. Don't access another module's repositories directly; use its public interface or events.
- Money is never a `double`. Use `BigDecimal` or integer minor units, with the currency attached.
- Every simulated entity exposed over the API carries `"provenance": "SYNTHETIC"`.
- No secrets in code or test fixtures.

## Issue labels

| Label | Meaning |
|---|---|
| [`good-first-issue`](https://github.com/mhnuk2007/finsim/labels/good-first-issue) | Small, well-scoped, mentored (see [docs/good-first-issues.md](docs/good-first-issues.md)) |
| [`help wanted`](https://github.com/mhnuk2007/finsim/labels/help%20wanted) | Intermediate community tasks (sample banks, tooling) |
| `roadmap` | Planned work from `docs/roadmap.md` |
| `needs-design` | Needs discussion or an ADR before coding |
| `bug`, `docs`, `question` | As expected |
| `milestone-1`, `milestone-2`... | Which milestone it belongs to |

## Review expectations

Maintainers aim to give a first response to every issue and pull request **within a few days**. If you haven't heard back after a week, ping the thread. Review feedback is about the code, not you. Small, focused PRs are reviewed faster.

## Security

Please do not open public issues for security vulnerabilities. Use GitHub's private vulnerability reporting: <https://github.com/mhnuk2007/finsim/security/advisories/new>. See [SECURITY.md](SECURITY.md). We'll acknowledge within a few days.

Because FinSim is a simulator, remember the boundary: no real credentials, card numbers, or personal data belong in issues, tests, or examples.

## Conduct

By participating you agree to follow the [Code of Conduct](CODE_OF_CONDUCT.md) (we use the Contributor Covenant 2.1).
