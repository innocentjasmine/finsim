# Deploying FinSim to Oracle Cloud Infrastructure (Always Free Tier)

This guide walks you through deploying a hosted pre-alpha FinSim sandbox onto an **Oracle Cloud Infrastructure (OCI) Always Free** virtual machine using Docker Compose and the Caddy automated TLS reverse proxy.

---

## 1. Architecture & Security Model

```
                    ┌────────────────────────────────────────────────────────┐
                    │               OCI Compute Instance (VM)                │
                    │                                                        │
Internet ─────────► │  [ Ports 80 & 443: Caddy Reverse Proxy ]               │
(HTTPS + Auto-TLS)  │    ├─ Automatic Let's Encrypt / ZeroSSL certificate    │
                    │    ├─ Strict security headers (HSTS, nosniff, DENY)    │
                    │    └─ Ingress rate limiting                            │
                    │                    │                                   │
                    │         (Internal Docker Network)                      │
                    │                    ├──► [ finsim-web:80 ] (Cockpit UI)   │
                    │                    ├──► [ finsim-site:80 ] (Site & Docs) │
                    │                    ▼                                   │
                    │          [ finsim-api:8080 ]                           │
                    │          ├── postgres:5432 (NO host port exposed)      │
                    │          ├── bank-a:9001 (internal mock)               │
                    │          ├── bank-b:9002 (internal mock)               │
                    │          └── atm-01:9005 (internal ATM mock)           │
                    └────────────────────────────────────────────────────────┘
```

### Security Safeguards:
- **No Direct Database Exposure:** PostgreSQL runs strictly on an internal Docker bridge network (`finsim-net`). Port 5432 is **never** published to the VM host or public internet.
- **SSRF & Metadata Defense:** The `prod` profile sets `allow-private-addresses: false` (blocking RFC 1918, loopback, CGNAT `100.64.0.0/10`, and IPv6 ULA `fc00::/7`) while explicitly allowing only Docker bridge service names (`FINSIM_REGISTRY_INTERNAL_HOSTS=bank-a,bank-b,atm-01`), and unconditionally rejects link-local metadata addresses (`169.254.169.254`, `fe80::/10`), preventing any external user from probing OCI instance metadata or internal networks.
- **CORS Restricted:** Cross-Origin Resource Sharing is controlled via `FINSIM_CORS_ALLOWED_ORIGINS` to allow your same-origin HTTPS domain (for example, `https://<your-domain>`) and any approved external dashboards (e.g. a Vercel deployment or local dev server).
- **Admin & Simulation-Control Guards ([#173](https://github.com/mhnuk2007/finsim/issues/173), [#177](https://github.com/mhnuk2007/finsim/issues/177), [#32](https://github.com/mhnuk2007/finsim/issues/32)):** The `prod` profile disables registry mutations (`POST /api/v1/networks`, `POST /api/v1/institutions`, `PATCH /api/v1/institutions/{id}`, `POST /api/v1/networks/{networkId}/members`, `DELETE /api/v1/networks/{networkId}/members/{institutionId}`) and fault-rule changes (`POST /api/v1/faults`, `DELETE /api/v1/faults`, `DELETE /api/v1/faults/{faultId}`), returning `403 ADMIN_DISABLED` to anonymous callers unless `Authorization: Bearer $FINSIM_ADMIN_TOKEN` is sent; `FINSIM_SIMULATION_CONTROL_ENABLED=false` also disables mutating virtual-clock and snapshot/reset routes (`POST /api/v1/clock/advance`, `POST /api/v1/simulations/snapshots`, `POST /api/v1/simulations/snapshots/{snapshotId}/restore`, `POST /api/v1/simulations/reset`) with `403 SIMULATION_CONTROL_DISABLED`. Read-only `GET` routes (`GET /api/v1/clock`, `GET /api/v1/simulations/status`, directory, and transfer status/trace) stay open so the Cockpit remains usable.
- **Automated TLS:** Caddy terminates TLS and negotiates certificates automatically via Let's Encrypt / ZeroSSL with zero manual renewal needed (`ACME_EMAIL` in `.env` sets the global Caddy `email` directive automatically).

> [!WARNING]
> **Public exposure boundary:** Per [SECURITY.md](../SECURITY.md), FinSim has no user accounts or RBAC. The `prod` guards close registry mutations (`FINSIM_PLATFORM_ADMIN_ENABLED=false`), fault-rule mutations (`FINSIM_PLATFORM_FAULT_INJECTION_ENABLED=false`), and virtual-clock / snapshot / reset mutations (`FINSIM_SIMULATION_CONTROL_ENABLED=false`) to anonymous visitors, while synthetic transfer routes (`POST /api/v1/networks/{networkId}/transfers`, `POST /api/v1/transfers/{transactionId}/resolve`, and the ATM withdrawal routes) remain open so the hosted Cockpit stays usable, and each call writes to the shared Postgres database. Hosted-demo transfer rate limits and retention are tracked in [#281](https://github.com/mhnuk2007/finsim/issues/281). Until then, treat a public instance as a disposable shared sandbox, or firewall/IP-allowlist ports 80/443 to trusted operators.
>
> If you set `FINSIM_PLATFORM_FAULT_INJECTION_ENABLED=true` to keep the Cockpit fault controls interactive, any visitor can inject, clear, or delete `DELAY`, `TIMEOUT`, or `DUPLICATE_DELIVERY` faults against `bank-a`, `bank-b`, and `atm-01`. Only do this on an instance where that is acceptable.

---

## 2. Provisioning the OCI Always Free Instance

1. Log in to the [Oracle Cloud Console](https://cloud.oracle.com).
2. Navigate to **Compute** &rarr; **Instances** &rarr; **Create Instance**.
3. Choose the configuration:
   - **Shape (Recommended):** `VM.Standard.A1.Flex` (Ampere Arm Processor)
     - OCPUs: `2` (up to 4 free)
     - Memory: `12 GB` (up to 24 GB free)
     - *Alternative:* `VM.Standard.E2.1.Micro` (AMD, 1 OCPU, 1 GB RAM)
   - **Image:** `Ubuntu 24.04 LTS` or `Oracle Linux 9`
   - **Networking:** Assign a public IPv4 address.
   - **SSH Keys:** Download your private key or upload your public key.
4. Click **Create** and wait for the instance status to turn green (**Running**). Note your **Public IP Address**.

---

## 3. Configuring OCI Security Lists (Network Firewall)

In the OCI Console:
1. Navigate to your Instance details &rarr; Click the **Virtual Cloud Network (VCN)** link &rarr; Select your **Public Subnet** &rarr; Click **Default Security List**.
2. Under **Ingress Rules**, ensure the following rules are present:

| Source CIDR | IP Protocol | Destination Port Range | Description |
|---|---|---|---|
| `0.0.0.0/0` | TCP | `22` | SSH Administration |
| `0.0.0.0/0` | TCP | `80` | HTTP (Caddy ACME Challenge & Redirect) |
| `0.0.0.0/0` | TCP | `443` | HTTPS (Caddy TLS Termination) |

> [!CAUTION]
> **Do NOT add ingress rules for port 5432, 5433, 8080, 9001, 9002, or 9005.** Internal database and API ports must remain strictly unreachable from the internet.

---

## 4. Configuring OS Firewall on the VM

SSH into your VM:
```bash
ssh -i /path/to/private-key ubuntu@<YOUR_PUBLIC_IP>
```

Oracle Cloud Linux images include host-level firewall rules that must be opened for HTTP/HTTPS:

### On Ubuntu:
```bash
sudo iptables -I INPUT 6 -p tcp --dport 80 -m conntrack --ctstate NEW,ESTABLISHED -j ACCEPT
sudo iptables -I INPUT 6 -p tcp --dport 443 -m conntrack --ctstate NEW,ESTABLISHED -j ACCEPT
sudo netfilter-persistent save
```

### On Oracle Linux:
```bash
sudo firewall-cmd --permanent --zone=public --add-service=http
sudo firewall-cmd --permanent --zone=public --add-service=https
sudo firewall-cmd --reload
```

---

## 5. Installing Docker & Docker Compose

Run the official Docker convenience script:
```bash
curl -fsSL https://get.docker.com -o get-docker.sh
sudo sh get-docker.sh
sudo usermod -aG docker $USER
# Log out and log back in for group changes to take effect:
exit
```

Re-connect via SSH and verify:
```bash
docker --version
docker compose version
```

---

## 6. Deploying FinSim

1. Clone the FinSim repository:
   ```bash
   git clone https://github.com/mhnuk2007/finsim.git
   cd finsim
   ```

2. Initialize your production `.env` file:
   ```bash
   cp .env.example .env
   ```

3. Edit `.env` with your preferred editor:
   ```bash
   nano .env
   ```
   Set strong values:
   ```env
   # Strong generated password:
   POSTGRES_PASSWORD=generate_a_random_32_char_secret_here

   # Your domain name pointing to the VM's public IP (e.g. finsim.yourdomain.com)
   # If testing directly on IP without a domain, set DOMAIN_NAME=:80
   DOMAIN_NAME=finsim.yourdomain.com

   # Site & Cockpit single-domain routing (site/ at /, web/ Cockpit at /cockpit/)
   NEXT_PUBLIC_COCKPIT_URL=https://finsim.yourdomain.com/cockpit/
   NEXT_PUBLIC_SITE_URL=https://finsim.yourdomain.com
   VITE_BASE_PATH=/cockpit/

   # Optional email for Let's Encrypt certificate notices
   ACME_EMAIL=your-email@example.com

   # Allowed CORS origins (include https://<DOMAIN_NAME> and any external dashboards)
   FINSIM_CORS_ALLOWED_ORIGINS=https://finsim.yourdomain.com,https://finsim.vercel.app,http://localhost:3000

   # Registry SSRF policy (blocks private addresses while allowing internal container hosts bank-a,bank-b,atm-01)
   FINSIM_REGISTRY_ALLOW_PRIVATE_ADDRESSES=false
   FINSIM_REGISTRY_INTERNAL_HOSTS=bank-a,bank-b,atm-01

   # Simulation control & admin guards (#173, #177). Keep false on a public instance.
   FINSIM_SIMULATION_CONTROL_ENABLED=false
   FINSIM_PLATFORM_ADMIN_ENABLED=false
   FINSIM_PLATFORM_FAULT_INJECTION_ENABLED=false
   # Optional operator token for guarded admin routes (at least 32 characters):
   #   openssl rand -hex 32
   FINSIM_ADMIN_TOKEN=paste_the_generated_token_here
   ```

   Leave `FINSIM_ADMIN_TOKEN` empty if you never need to change the registry or fault rules on the live instance. Keep the token out of shell history and version control; FinSim never logs it.

> [!TIP]
> **Swap Space & Builds for Micro Instances (`VM.Standard.E2.1.Micro`):**
> If deploying on a 1 GB RAM Micro instance, configure 2 GB of swap memory to prevent the Linux OOM killer during Gradle/Vite builds or JVM startup:
> ```bash
> sudo fallocate -l 2G /swapfile && sudo chmod 600 /swapfile && sudo mkswap /swapfile && sudo swapon /swapfile
> echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab
> ```
> To avoid OOM kills or heavy swap thrashing during in-Docker builds on 1 GB RAM VMs (both Gradle builds for Java services and `next build` for `finsim-site`), build sequentially with `docker compose -f docker-compose.prod.yml build --parallel 1`, or rebuild one service at a time (`docker compose -f docker-compose.prod.yml up -d --no-deps --build <service>`). Track [#350](https://github.com/mhnuk2007/finsim/issues/350) before relying on pre-built host JARs inside `finsim-api/build/libs/`, because retained artifacts can override checked-out sources.

> **Note on static frontend builds:** Both `site/` (`@fontsource-variable/*` via `next/font/local`) and `web/` (`@fontsource/*`) bundle fonts locally during `npm ci`, so Docker builds compile cleanly offline with zero runtime or build-time dependency on external Google Fonts servers.

4. Build and start the production stack:
   ```bash
   docker compose -f docker-compose.prod.yml up -d --build
   ```

5. Check container health status:
   ```bash
   docker compose -f docker-compose.prod.yml ps
   ```
   You should see all containers running and healthy:
   - `finsim-postgres` (healthy)
   - `finsim-bank-a` (healthy)
   - `finsim-bank-b` (healthy)
   - `finsim-atm-01` (healthy)
   - `finsim-api` (healthy)
   - `finsim-web` (healthy)
   - `finsim-site` (healthy)
   - `finsim-caddy` (running)

---

## 7. Verification

Verify the deployment from your local machine:

1. **Public Website (`site/`) & Simulation Cockpit (`web/`):**
   ```bash
   curl -i https://<your-domain>/
   curl -i https://<your-domain>/cockpit/
   curl -i https://<your-domain>/sitemap.xml
   curl -i https://<your-domain>/llms.txt
   curl -i https://<your-domain>/nonexistent-seo-check
   ```
   Expected responses: `HTTP/2 200` serving the static Next.js website & docs hub (`site/`) at `/`, `/sitemap.xml` (`public, max-age=0, must-revalidate`), and `/llms.txt`; `HTTP/2 200` serving the Vite/React Simulation Cockpit (`web/`) at `/cockpit/` (connected in **Live API** mode via same-origin `/api/*` and `/actuator/health`, with `X-Robots-Tag: noindex, follow` on query-parameterized URLs such as `/cockpit/?tab=faults`); `HTTP/2 308` trailing-slash redirects on non-slash site directories (e.g. `/product` → `/product/`); `Cache-Control: public, max-age=31536000, immutable` on `/_next/static/*` and `/cockpit/assets/*`; and `HTTP/2 404` with `X-Robots-Tag: noindex, nofollow` and `Cache-Control: no-store` on missing routes.

   Check the API documentation separately:
   ```bash
   curl -i https://<your-domain>/swagger-ui.html
   curl -i https://<your-domain>/swagger-ui/index.html
   curl -i https://<your-domain>/v3/api-docs
   curl -i https://<your-domain>/v3/api-docs/swagger-config
   ```
   Expect a redirect from `/swagger-ui.html` to `/swagger-ui/index.html`, Swagger UI HTML at the destination, and JSON from both OpenAPI endpoints. Documentation requests must reach the API, rather than return the website or Cockpit HTML fallback.

2. **Health Check:**
   ```bash
   curl -i https://<your-domain>/actuator/health
   ```
   Expected response:
   ```json
   HTTP/2 200
   {"status":"UP"}
   ```

3. **CORS Preflight Test (for external frontend origins):**
   ```bash
   curl -i -X OPTIONS https://<your-domain>/api/v1/networks/sandbox/directory \
     -H "Origin: https://finsim.vercel.app" \
     -H "Access-Control-Request-Method: GET"
   ```
   Expected response:
   ```http
   HTTP/2 200
   access-control-allow-origin: https://finsim.vercel.app
   access-control-allow-methods: GET,POST,PUT,DELETE,PATCH,OPTIONS
   ```

4. **Admin Guard:**
   Anonymous mutating calls must be rejected, while reads stay open:
   ```bash
   curl -i -X POST https://<your-domain>/api/v1/networks \
     -H "Content-Type: application/json" \
     -d '{"id":"guard-check","name":"Guard check","currencies":["USD"]}'
   # HTTP/2 403  {"code":"ADMIN_DISABLED", ...}

   curl -i https://<your-domain>/api/v1/networks
   # HTTP/2 200
   ```
   With the operator token configured, the same `POST` succeeds (`201`, or `200` on replay):
   ```bash
   curl -i -X POST https://<your-domain>/api/v1/networks \
     -H "Authorization: Bearer $FINSIM_ADMIN_TOKEN" \
     -H "Content-Type: application/json" \
     -d '{"id":"guard-check","name":"Guard check","currencies":["USD"]}'
   ```

5. **Verify Database Isolation:**
   Attempting to connect to port 5432 or 5433 from outside the VM should be completely rejected or timed out:
   ```bash
   nc -zv <YOUR_PUBLIC_IP> 5432
   # Connection timed out or refused
   ```

---

## 8. Maintenance & Backups

- **Viewing logs:**
  ```bash
  docker compose -f docker-compose.prod.yml logs -f finsim-api
  docker compose -f docker-compose.prod.yml logs -f caddy
  ```
- **Publishing site-only documentation changes** after the reviewed revision reaches your deployment checkout. Confirm `NEXT_PUBLIC_SITE_URL` matches your public HTTPS origin and `NEXT_PUBLIC_COCKPIT_URL` points to `/cockpit/` before rebuilding. The static export embeds both values. A GitHub PR alone does not update Caddy.
  ```bash
  docker compose -f docker-compose.prod.yml up -d --no-deps --build finsim-site
  docker compose -f docker-compose.prod.yml ps finsim-site
  ```
  Check `/quickstart/` and `/docs/fault-injection/`. Follow the Demo link and check the selected mode without submitting a transfer.
- **Updating to latest version:**
  ```bash
  git pull origin main
  docker compose -f docker-compose.prod.yml up -d --build
  ```
- **Backing up PostgreSQL data:**
  ```bash
  docker compose -f docker-compose.prod.yml exec postgres pg_dump -U finsim finsim > finsim_backup_$(date +%F).sql
  ```
