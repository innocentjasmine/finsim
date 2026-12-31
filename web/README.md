# FinSim Simulation Cockpit (`web/`)

Interactive frontend workbench for **FinSim** — visualize network topologies across selectable networks, register and join institutions with explicit capabilities, inject and atomically clear deterministic faults (`DELAY`, `TIMEOUT`, `DUPLICATE_DELIVERY` with optional workflow `stage` targeting, `RESPONSE_LOST_AFTER_PROCESSING` timeout behavior, optional PRNG `seed`, and `DELETE /api/v1/faults`), run transfers or chaos presets (including `Lost Ack After Processing ($50)` and `Test 409 Conflict`), inspect and advance simulated business time via the Virtual Clock header bar (`VirtualClockWidget`, with `Read-Only (Prod Guard)` awareness), inspect Two-Clocks (`virtualAt`, `TIME_ADVANCED`) execution trace waterfalls (with traversed `UNKNOWN` state and `Copy CLI`), share deep links via two-way URL query state (`?tab=&mode=&network=&tx=`), and resolve `UNKNOWN` transactions per ADR 0001.

Fonts (`Space Grotesk` and `JetBrains Mono`) are bundled locally via `@fontsource/*` (`web/src/main.tsx`), and query-parameterized views set `noindex, follow` (`web/src/lib/robotsMeta.ts` + `deploy/caddy/Caddyfile` `X-Robots-Tag`) while keeping canonical `/cockpit/` indexable.

## Accessibility verification

Accessibility is reviewed on a documented, limited scope rather than guaranteed across the entire application. **Last reviewed: 25 December 2026.**

### Automated checks vs. manual testing

- **Automated in CI (`web` and `web-e2e` jobs in `.github/workflows/ci.yml`):** `npm run typecheck`, `npm run test` (Vitest / React Testing Library), `npm run build`, `python scripts/check-cockpit-motion.py` (Playwright Chromium check serving the built `web/dist` bundle via `vite preview` in normal and reduced-motion contexts, waiting for topology edges and asserting animated payment edges, added in [#479](https://github.com/mhnuk2007/finsim/pull/479)), `docker build`, and `npm run test:e2e`. Failure artifacts (`cockpit-motion-failure-*.png`, `*.json`, `*-trace.zip`, and `web/test-results/`) are uploaded on CI failure. These verify rendering, motion preference handling, and DOM queries. `web/e2e/contrast.spec.ts` also measures the text contrast of the four views, the header panels and the mobile navigation with axe-core, in both themes, with the controls at rest, hovered, focused and pressed. They do **not** run a full browser accessibility audit, verify visual focus order, or test assistive technologies.
- **Automated in CI (`documentation` job):** `scripts/check-docs-browser.py` runs Playwright Chromium checks (light and dark themes, keyboard activation, the keys of the homepage tabs, viewport widths, and layout containment) against the **public `site/` export only**; `/cockpit/` is stubbed in that job.
- **Manual testing:** No end-to-end manual keyboard, contrast, or screen-reader audit is recorded as passing across all Cockpit views yet.

### Current scope & status (25 December 2026)

| Area | Views / themes / input methods | Verification type | Status |
| --- | --- | --- | --- |
| Cockpit components | Workbench, Fault Rules, Traces, Network, Virtual Clock header (jsdom via Vitest/RTL) | Automated unit/component tests | Passing in CI (does not test real layout, contrast, or focus trapping) |
| Workbench by keyboard, closed mobile drawer | Every `Tab` stop at `320px`, `683px` (`1366px` at 200% zoom) and `1366px`; light & dark themes | Automated Playwright check (`web/e2e/accessibility.spec.ts`, [#318](https://github.com/mhnuk2007/finsim/issues/318)) | Passing in CI: each control is whole in the window with a focus outline, and the closed drawer is `inert`; the other views are not part of it |
| Text contrast | Workbench, Fault Rules, Traces, Network, header panels, mobile navigation; light & dark themes | Automated axe-core scan ([#373](https://github.com/mhnuk2007/finsim/issues/373)) | Passing in CI at `4.5:1` for normal text; icons, borders and text that axe cannot decide are not part of it |
| Dialogs, disclosures, short/tablet layouts, dynamic trace graphs | All Cockpit views, light & dark themes, keyboard & touch | Manual review | **Not yet verified** |
| Screen readers & assisted-user testing | NVDA / VoiceOver / TalkBack, speech control, zoom/reflow | Manual / assisted-user testing | **Not yet verified** |

See [known limitations](../docs/known-limitations.md), the original review findings in [#386](https://github.com/mhnuk2007/finsim/issues/386), and the tracked keyboard and screen-reader work in [#318](https://github.com/mhnuk2007/finsim/issues/318) (plus [#374](https://github.com/mhnuk2007/finsim/issues/374) for accessible names and [#372](https://github.com/mhnuk2007/finsim/issues/372) for reduced motion).

### Manual verification checklist

Do **not** reinstate a broad WCAG AA conformance claim in this README until all three review areas below—**keyboard review**, **contrast review**, and **assisted-user / assistive-technology checks**—have been completed, fixed, and dated here:

- [ ] **Keyboard review:** Tab order, visible focus, Escape/focus-return for dialogs and disclosures, and no offscreen focus inside the collapsed mobile drawer (`390px` and short/tablet viewports) across Workbench, Fault Rules, Traces, and Network views.
- [ ] **Contrast review:** Measure text and control contrast (`>= 4.5:1` normal text, `>= 3:1` large text and UI components) in both **light** and **dark** themes, including active navigation items, badges, form controls, and dynamic trace/topology states.
- [ ] **Reflow & motion:** Verify `320px` / `200%` zoom reflow and `prefers-reduced-motion` behavior across Cockpit views and trace graphs.
- [ ] **Assisted-user / assistive-technology checks:** Exercise primary workflows (`Lost Ack After Processing ($50)` → `Resolve Transfer`, Fault Rules, Traces, Virtual Clock) with at least one screen reader and keyboard-only/speech navigation, recording the exact tools, views, themes, and date.

## Quickstart (30 seconds — Zero Backend Required)

```bash
cd web
npm ci
npm run dev
```

Open `http://localhost:3000`. The Cockpit starts in **Demo Mode** with a stateful in-browser FinSim engine (`10^-8` fixed-point balances, deterministic seeded PRNG, and seeded `bank-a`/`bank-b` accounts including `ACC-1`, `ACC-2`, `ACC-CLOSED` for `AC04`, and `ACC-EUR` for `AM03` on `sandbox`), so you can test the full `TIMEOUT → UNKNOWN → Resolve` loop and rejection paths immediately without Java or Docker. Demo history lives in the current tab. A new tab cannot recover a payment from its ID. **Reset** in the header restores the seeded state and drops requests that have not run yet. It asks first when the session has changes to lose. In Live mode, Traces lists transfers for the selected network and active simulation run, including transfers created outside the Cockpit. Use Previous and Next to page through the list or look up any transfer by its transaction ID.

For the [guided exercise](../docs/quickstart.md), use a fresh [hosted Demo tab](https://finsim.mhnuk2007.tech/cockpit/?tab=workbench&mode=demo&network=sandbox). Choose **Lost Ack After Processing ($50)**, then **Run Preset** once, then **Resolve Transfer**. Expect the same $550 destination balance before and after confirmation. Check the header before acting. The production Compose configuration defaults to Live. Read the [known limitations](../docs/known-limitations.md) before testing replay or changing shared rules.

### Recover a lost debit reply

Use the [standard $100 Demo form](../docs/quickstart.md#recovery-cases) in a fresh tab. Inject a one-use `TIMEOUT` for `bank-a` at `DEBIT` with `RESPONSE_LOST_AFTER_PROCESSING`. Send once, then resolve the original transfer. The sender stays at $900. The recipient moves from $500 to $600 after the credit status lookup returns 404. For a rejected reversal, see [manual review](../docs/contract-v1.md#pending-reversals).

## Connecting to Live `finsim-api`

1. Start the backend stack from the repository root:
   ```bash
   docker compose up -d
   ```
2. Run `npm run dev` inside `web/` and switch the top-bar toggle from **Demo Mode** to **Live API** (or configure the runtime **Live API Base URL** and optional session-only **Operator Token** in the top-bar popover; the token is held in memory / `sessionStorage` only and sent as `Authorization: Bearer <token>`).
3. Vite proxies `/api/*` and `/actuator/*` to `http://localhost:8080` by default (override via `VITE_API_TARGET`). For hosted deployments, either serve behind the bundled Caddy reverse proxy (`VITE_DEFAULT_MODE=live` and `VITE_API_BASE_URL=""` for same-origin `/api/*`), or set `VITE_API_BASE_URL` / runtime Base URL to your hosted endpoint (with your origin added to `FINSIM_CORS_ALLOWED_ORIGINS`). The header shows **Checking** until the first answer, **Connected** only for a health document with the status `UP`, and otherwise **Unreachable**; the popover says why. An answer that is not the documented one, an HTML page for example, is reported as `INVALID_RESPONSE`. When guarded endpoints return `401` or `403 ADMIN_DISABLED`, the header surfaces a **Read-Only Mode** badge while read-only directory/trace/clock views stay active.

## Build, Typecheck & Test

Run from `web/` with dependencies installed. Keep the full repository checkout for type checking and Vitest. The recovery tests import the [shared JSON fixture](../contract/fixtures/adr0001-unknown-recovery-cases.json) from outside `web/`. `src/api/contract.test.ts` compiles the [captured API responses](../contract/fixtures/api-responses.json) against `src/api/types.ts` and compares its enums with the contract.

```bash
npm run typecheck
npm run test
npm run build
```

For the Demo engine and Workbench recovery tests only, run

```bash
npm run test -- src/mocks/demoEngine.test.ts src/features/workbench/demoLostDebitFlow.test.tsx
```

`npm run build` uses [tsconfig.build.json](tsconfig.build.json) to exclude test files and test setup before Vite bundles the app. This keeps the Docker build context at `./web`. Run the full type check and tests separately. See the [matching Java checks](../CONTRIBUTING.md#payment-recovery-tests).

### Chromium smoke tests

From `web/` with Node.js 22 installed, run

```bash
npm ci
npx playwright install chromium
npm run test:e2e
```

On Linux, use `npx playwright install --with-deps chromium` if system dependencies are missing. The suite builds the production Cockpit in Demo Mode and starts Vite preview on `127.0.0.1:4173` automatically. No Spring Boot, PostgreSQL, or participant banks are needed. The port must be free.

Failed tests retain screenshots and traces under `test-results/`. Open a trace with `npx playwright show-trace test-results/<test-directory>/trace.zip`. To run one test, use `npm run test:e2e -- --grep "storage is denied"`.

To repeat the CI motion check locally after `npm run build` (from the repository root with Python 3.12 and `playwright==1.62.0` installed):

```bash
python scripts/check-cockpit-motion.py
```

Pass `--repeat N` to stress-test multiple consecutive runs against `web/dist`.

## Docker & Caddy (Oracle Cloud ARM64 / AMD64)

Run the commands below from the repository root. `web/Dockerfile` uses `caddy:2-alpine` (matching `deploy/caddy/Caddyfile` and `docker-compose.prod.yml`) to serve the built static Cockpit with gzip/zstd compression, immutable `Cache-Control` for hashed `/assets/*`, SPA fallback, and `/healthz`:

```bash
docker build -t finsim-web ./web
docker run -p 3000:80 -e FINSIM_API_UPSTREAM=host.docker.internal:8080 --add-host host.docker.internal:host-gateway finsim-web
```

`FINSIM_API_UPSTREAM` is the `host:port` that the container proxies `/api/*` and `/actuator/health*` to. The `web` profile of [`docker-compose.yml`](../docker-compose.yml) sets it to `finsim-api:8080`. Without it these paths answer `502 LIVE_API_NOT_CONFIGURED`, and Live mode needs a **Live API Base URL**.

In production, [`docker-compose.prod.yml`](../docker-compose.prod.yml) and [`deploy/caddy/Caddyfile`](../deploy/caddy/Caddyfile) build `finsim-web` with `VITE_DEFAULT_MODE=live` and `VITE_BASE_PATH=/cockpit/`, routing `/api/*`, `/actuator/health*`, `/swagger-ui*` (including `/swagger-ui.html`), and `/v3/api-docs*` to `finsim-api:8080`, `/cockpit/*` to `finsim-web:80`, and the root fallback `handle` to `finsim-site:80`.
