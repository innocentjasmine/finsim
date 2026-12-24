# FinSim Simulation Cockpit (`web/`)

Interactive frontend workbench for **FinSim** — visualize network topologies across selectable networks, register and join institutions with explicit capabilities, inject and atomically clear deterministic faults (`DELAY`, `TIMEOUT`, `DUPLICATE_DELIVERY` with optional workflow `stage` targeting, `RESPONSE_LOST_AFTER_PROCESSING` timeout behavior, optional PRNG `seed`, and `DELETE /api/v1/faults`), run transfers or chaos presets (including `Lost Ack After Processing ($50)` and `Test 409 Conflict`), inspect and advance simulated business time via the Virtual Clock header bar (`VirtualClockWidget`, with `Read-Only (Prod Guard)` awareness), inspect Two-Clocks (`virtualAt`, `TIME_ADVANCED`) execution trace waterfalls (with traversed `UNKNOWN` state and `Copy CLI`), share deep links via two-way URL query state (`?tab=&mode=&network=&tx=`), and resolve `UNKNOWN` transactions per ADR 0001.

Fonts (`Space Grotesk` and `JetBrains Mono`) are bundled locally via `@fontsource/*` (`web/src/main.tsx`), and query-parameterized views set `noindex, follow` (`web/src/lib/robotsMeta.ts` + `deploy/caddy/Caddyfile` `X-Robots-Tag`) while keeping canonical `/cockpit/` indexable.

## Accessibility verification

Accessibility is reviewed on a documented, limited scope rather than guaranteed across the entire application. As of 24 December 2026, the existing CI workflow runs automated smoke and build checks, but it does not establish full WCAG conformance or cover every view and assistive technology. Manual keyboard and contrast review remains required for the Cockpit, especially collapsed navigation, short/tablet layouts, light-theme controls, dialogs, disclosures, and dynamic trace graphs. Automated results and manual findings are linked from the [known limitations](../docs/known-limitations.md) and issue [#386](https://github.com/mhnuk2007/finsim/issues/386). See [#318](https://github.com/mhnuk2007/finsim/issues/318) for the tracked keyboard and screen-reader work.

## Quickstart (30 seconds — Zero Backend Required)

```bash
cd web
npm ci
npm run dev
```

Open `http://localhost:3000`. The Cockpit starts in **Demo Mode** with a stateful in-browser FinSim engine (`10^-8` fixed-point balances, deterministic seeded PRNG, and seeded `bank-a`/`bank-b` accounts including `ACC-1`, `ACC-2`, `ACC-CLOSED` for `AC04`, and `ACC-EUR` for `AM03` on `sandbox`), so you can test the full `TIMEOUT → UNKNOWN → Resolve` loop and rejection paths immediately without Java or Docker. Demo history lives in the current tab. A new tab cannot recover a payment from its ID. In Live mode, Traces lists transfers for the selected network and active simulation run, including transfers created outside the Cockpit. Use Previous and Next to page through the list or look up any transfer by its transaction ID.

For the [guided exercise](../docs/quickstart.md), use a fresh [hosted Demo tab](https://finsim.mhnuk2007.tech/cockpit/?tab=workbench&mode=demo&network=sandbox). Choose **Lost Ack After Processing ($50)** once, then **Resolve Transfer**. Expect the same $550 destination balance before and after confirmation. Check the header before acting. The production Compose configuration defaults to Live. Read the [known limitations](../docs/known-limitations.md) before testing replay or changing shared rules.

### Recover a lost debit reply

Use the [standard $100 Demo form](../docs/quickstart.md#recovery-cases) in a fresh tab. Inject a one-use `TIMEOUT` for `bank-a` at `DEBIT` with `RESPONSE_LOST_AFTER_PROCESSING`. Send once, then resolve the original transfer. The sender stays at $900. The recipient moves from $500 to $600 after the credit status lookup returns 404. For a rejected reversal, see [manual review](../docs/contract-v1.md#pending-reversals).

## Connecting to Live `finsim-api`

1. Start the backend stack from the repository root:
   ```bash
   docker compose up -d
   ```
2. Run `npm run dev` inside `web/` and switch the top-bar toggle from **Demo Mode** to **Live API** (or configure the runtime **Live API Base URL** and optional session-only **Operator Token** in the top-bar popover; the token is held in memory / `sessionStorage` only and sent as `Authorization: Bearer <token>`).
3. Vite proxies `/api/*` and `/actuator/*` to `http://localhost:8080` by default (override via `VITE_API_TARGET`). For hosted deployments, either serve behind the bundled Caddy reverse proxy (`VITE_DEFAULT_MODE=live` and `VITE_API_BASE_URL=""` for same-origin `/api/*`), or set `VITE_API_BASE_URL` / runtime Base URL to your hosted endpoint (with your origin added to `FINSIM_CORS_ALLOWED_ORIGINS`). When guarded endpoints return `401` or `403 ADMIN_DISABLED`, the header surfaces a **Read-Only Mode** badge while read-only directory/trace/clock views stay active.

## Build, Typecheck & Test

Run from `web/` with dependencies installed. Keep the full repository checkout for type checking and Vitest. The recovery tests import the [shared JSON fixture](../contract/fixtures/adr0001-unknown-recovery-cases.json) from outside `web/`.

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

## Docker & Caddy (Oracle Cloud ARM64 / AMD64)

Run the commands below from the repository root. `web/Dockerfile` uses `caddy:2-alpine` (matching `deploy/caddy/Caddyfile` and `docker-compose.prod.yml`) to serve the built static Cockpit with gzip/zstd compression, immutable `Cache-Control` for hashed `/assets/*`, SPA fallback, and `/healthz`:

```bash
docker build -t finsim-web ./web
docker run -p 3000:80 finsim-web
```

In production, [`docker-compose.prod.yml`](../docker-compose.prod.yml) and [`deploy/caddy/Caddyfile`](../deploy/caddy/Caddyfile) build `finsim-web` with `VITE_DEFAULT_MODE=live` and `VITE_BASE_PATH=/cockpit/`, routing `/api/*`, `/actuator/health*`, `/swagger-ui*` (including `/swagger-ui.html`), and `/v3/api-docs*` to `finsim-api:8080`, `/cockpit/*` to `finsim-web:80`, and the root fallback `handle` to `finsim-site:80`.
