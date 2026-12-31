# FinSim Public Website & Docs Hub (`site/`)

Standalone Next.js (App Router) marketing site and technical documentation hub for FinSim, decoupled from the Vite + React 19 Simulation Cockpit (`web/`).

## Local Development

```bash
cd site
cp .env.example .env.local
npm ci
npm run dev
```

The development server runs at `http://localhost:3001` (leaving port `3000` free for the `web/` Simulation Cockpit).

## Environment Variables

| Variable | Default | Purpose |
|---|---|---|
| `NEXT_PUBLIC_COCKPIT_URL` | `/quickstart/` fallback (`https://finsim.mhnuk2007.tech/cockpit/` in `.env.example`, `/cockpit/` in `docker-compose.prod.yml`) | Target URL for "Launch Simulation Cockpit" CTAs |
| `NEXT_PUBLIC_SITE_URL` | `https://finsim.mhnuk2007.tech` | Canonical origin for `sitemap.xml`, `robots.txt`, JSON-LD, and Open Graph metadata |

Demo links preserve the configured Cockpit path and select `mode=demo`, `tab=workbench` and `network=sandbox`. With no configured URL the homepage opens Quickstart, which points to the local Vite server on port 3000. The supplied `.env.example` points to the hosted Cockpit. Use `/cockpit/` behind the production proxy. The site reads these public values at build time.

## Verification

Run from the repository root with Node.js 22 and an active Python 3.12 virtual environment. Install the dependencies once, then repeat the last three commands after editing. Set `NEXT_PUBLIC_COCKPIT_URL=/cockpit/` before building to check the production proxy path.

```bash
python -m pip install PyYAML==6.0.3 jsonschema==4.26.0
npm --prefix site ci
npm --prefix site run typecheck
npm --prefix site run build
python scripts/check-docs.py
```

The check compares implemented rows and response codes in the [API catalogue](../docs/api-catalogue.md) with OpenAPI. It validates the [shared payloads](src/lib/payment-example.json) against the contract and the [offline scenario](../docs/scenarios/lost-credit-timeout-and-recovery.yaml), then checks internal links, fragments and Demo query parameters in `site/out/`. It does not contact participants or run the payment engine.

To repeat the CI browser check, use the production path when building. In Bash use `export NEXT_PUBLIC_COCKPIT_URL=/cockpit/` and in PowerShell use `$env:NEXT_PUBLIC_COCKPIT_URL = "/cockpit/"` before running the build above. From the repository root, run

```bash
python -m pip install playwright==1.62.0
python -m playwright install chromium
python scripts/check-docs-browser.py
```

The script serves the export on a temporary loopback port. It exercises keyboard activation, clipboard content, all five steps at six widths in light and dark themes, and Quickstart navigation to a local Cockpit stub. It also measures the text contrast of every page with axe-core, which `npm ci` installs, in both themes, with links and buttons at rest, hovered, focused and pressed. A browser failure writes `docs-failure.png`. On Linux, CI uses `python -m playwright install --with-deps chromium` to include system dependencies.

To follow the local Quickstart as CI does, commit your changes, build the site and run `python scripts/check-quickstart.py` with JDK 21 and Docker Compose. It runs every Bash block of the built page in one shell, in a clone of the last commit and a Compose project of its own, which it deletes afterwards. Stop your own stack first, since both use the same ports. The PowerShell blocks are not run.

For a manual browser check, run `python -m http.server 8000 --directory site/out`. At `http://localhost:8000/` try all five recorder steps at 360 px and desktop widths. Copy the debit and credit JSON, compare the transaction IDs and distinct directions, then follow Quickstart. Verify that the Demo link selects the sandbox Workbench. Python only serves the static site, so use the deployed proxy or run the local Cockpit to open the simulator.

## Routes

- `/` — Home landing page with interactive ADR 0001 horizon instrument, flight recorder, `finsim/v1` conformance bench, comparison block, 1:1 Engineering FAQ, and JSON-LD structured data
- `/product/` — Architecture, transfer state machine, and shipped-vs-planned matrix
- `/quickstart/` — Demo, offline replay and local Docker Compose paths with Bash and PowerShell setup, a replay and a reset
- `/docs/`, `/docs/architecture/`, `/docs/contract/`, `/docs/unknown-reconciliation/`, `/docs/fault-injection/` — Technical documentation hub with `TechArticle` + `BreadcrumbList` JSON-LD
- `/use-cases/`, `/academia/`, `/roadmap/`, `/contributing/`, `/about/` — Audience, citation, roadmap, and governance pages
- `/sitemap.xml`, `/robots.txt`, `/llms.txt` — Generated trailing-slash SEO sitemap, crawler rules, and agentic markdown summary
- `404.html` — Custom not-found page served by Caddy `handle_errors` with HTTP `404` and `X-Robots-Tag: noindex, nofollow`

## Fonts & Offline Static Export

Fonts (`Space Grotesk` and `JetBrains Mono`) are bundled locally via `next/font/local` and `@fontsource-variable/*` (`site/src/app/layout.tsx`) so `next build` and Docker image builds compile offline with zero outbound requests to Google Fonts and emit immutable `.woff2` assets under `/_next/static/media/`.

## Oracle Cloud / Docker Static Deployment

`site/` uses Next.js static export (`output: "export"`, `trailingSlash: true`) served by `caddy:2-alpine` (`< 15 MB` RAM, zero Node.js runtime in production, `linux/amd64` and `linux/arm64` compatible) with `308` trailing-slash directory redirects, immutable `Cache-Control` headers for `/_next/static/*`, revalidation headers on HTML/XML/text routes, and true HTTP `404` error handling:

```bash
docker build ./site \
  --build-arg NEXT_PUBLIC_COCKPIT_URL=https://finsim.mhnuk2007.tech/cockpit/ \
  --build-arg NEXT_PUBLIC_SITE_URL=https://finsim.mhnuk2007.tech \
  -t finsim-site
```

In `docker-compose.prod.yml` and `deploy/caddy/Caddyfile`, `finsim-site` serves at the root of `DOMAIN_NAME` while `finsim-web` is mounted at `/cockpit/` (`NEXT_PUBLIC_COCKPIT_URL=/cockpit/` by default). Set `NEXT_PUBLIC_SITE_URL=https://<DOMAIN_NAME>` in `.env` so canonical URLs and `sitemap.xml` match your domain.
