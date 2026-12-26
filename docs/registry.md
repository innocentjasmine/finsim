# Registry: institutions and networks

The registry knows which institutions exist, what they declared they can do, where to reach them, and which network they belong to. It lives in the `finsim-registry` module and owns the `registry_*` tables.

## Concepts

- **Institution:** an independently owned service (`id`, `name`, `type`, `baseUrl`, declared `capabilities` — `BANK`, `MERCHANT`, `PAYMENT_GATEWAY`, `ATM`, or `CUSTOM`). Registering one does not run any of its code; FinSim only calls its contract endpoints.
- **Capability:** `ACCOUNT_DEBIT`, `ACCOUNT_CREDIT`, `STATUS_QUERY`, `CASH_DISPENSE`. FinSim routes a call only to an institution that declared the matching capability.
- **Network:** a controlled environment with member institutions and currencies. The seeded network is `sandbox` (USD only); custom networks can be created through the API or CLI.
- **Scheme:** the rules a network applies. Milestone 1 has one hardcoded scheme, `sandbox-v1`, with one workflow, `wf.transfer.v1` (debit, then credit).

Everything is labeled `"provenance": "SYNTHETIC"`.

## HTTP API

| Method and path | Purpose |
|---|---|
| `POST /api/v1/institutions` | Register an institution. Idempotent by `id`: identical request returns `200`; a different definition for the same id returns `409`. First registration returns `201`. |
| `GET /api/v1/institutions` | List institutions |
| `GET /api/v1/institutions/{id}` | One institution (`404` if unknown) |
| `PATCH /api/v1/institutions/{id}` | Set status to `ACTIVE` or `SUSPENDED`; suspension blocks subsequent routing. |
| `POST /api/v1/networks` | Create a network. First creation returns `201`, matching definition returns `200`, conflicting definition returns `409`. |
| `GET /api/v1/networks` | List networks |
| `GET /api/v1/networks/{networkId}` | One network, with `memberIds`, `currencies`, and `scheme` |
| `GET /api/v1/networks/{networkId}/directory` | Participant directory discovery: active members, base URLs, and capabilities |
| `POST /api/v1/networks/{networkId}/members` | Add `{"institutionId": "..."}` to a network. Idempotent |
| `DELETE /api/v1/networks/{networkId}/members/{institutionId}` | Remove membership (`204`; `404` if network or membership is missing). |

Registry mutations return `403 ADMIN_DISABLED` when `finsim.platform.admin-enabled=false`
and no valid `Authorization: Bearer $FINSIM_ADMIN_TOKEN` is sent.
It defaults to `true` for local development and `false` under the `prod` profile. See
[SECURITY.md](../SECURITY.md), the [API catalogue](api-catalogue.md), and the
[OpenAPI contract](../contract/finsim-v1.openapi.yaml).

Registration is idempotent by its natural key instead of an `Idempotency-Key` header, because it is an administration call rather than a financial mutation.

Errors always look like `{"code": "...", "message": "..."}`:

| Code | HTTP | When |
|---|---|---|
| `INVALID_INSTITUTION` | 400 | Bad id, missing/invalid name, currencies or capabilities, or a rejected `baseUrl` |
| `INVALID_REQUEST` | 400 | Malformed or missing request body |
| `INSTITUTION_NOT_FOUND`, `NETWORK_NOT_FOUND` | 404 | Unknown id |
| `MEMBER_NOT_FOUND` | 404 | Membership does not exist |
| `ADMIN_DISABLED` | 403 | Registry mutations (`POST` networks, `POST`/`PATCH` institutions, `POST`/`DELETE` members) when `finsim.platform.admin-enabled=false` (the `prod` default) and no valid admin bearer token is sent; see [SECURITY.md](../SECURITY.md) |
| `INSTITUTION_ALREADY_EXISTS`, `NETWORK_ALREADY_EXISTS` | 409 | Same id, different definition |
| `INSTITUTION_SUSPENDED`, `NOT_A_MEMBER`, `CAPABILITY_NOT_SUPPORTED` | 422 | Raised by routing checks inside FinSim |

These are registry errors. During ordinary transfer creation, an unknown network returns 404. A missing capability or a failed routing check can produce a created transfer with `state: REJECTED`. Inspect its `reasonCode` even after HTTP 201.

## Creating a custom network

```bash
curl -X POST http://localhost:8080/api/v1/networks \
  -H 'Content-Type: application/json' \
  -d '{"id":"custom-net","name":"Custom Network","currencies":["USD","EUR"]}'
```

All three fields are required. IDs must match `[a-z0-9][a-z0-9-]{1,62}`
(2–63 characters). Names must be non-blank and at most 100 characters before
trimming. Currencies must be a non-empty array of three uppercase letters per entry.
Names are stored trimmed; currencies are compared as a set, ignoring order and duplicates.
An identical repeat returns the current network, including any members added since creation.
A different name or currency set for an existing ID returns `409 NETWORK_ALREADY_EXISTS`
and leaves the existing definition and membership intact. Concurrent requests for a new ID
create exactly one network: the winner returns `201`, and the others return `200` for
a matching definition or `409` for a different definition. No `Idempotency-Key` is needed.
New networks have empty membership, the existing `sandbox-v1` scheme, and `SYNTHETIC` provenance.

The shared production administration guard uses `finsim.platform.admin-enabled`
(`FINSIM_PLATFORM_ADMIN_ENABLED`, `false` in `prod`) with an optional operator token via
`FINSIM_ADMIN_TOKEN` (`Authorization: Bearer <token>`).

## CLI

These examples assume administration is enabled and both the API and your bank run on the host. For Compose, use the [service address](#seed-data) visible to the API. When the server requires an operator token, pass `--admin-token <token>` or set `FINSIM_ADMIN_TOKEN` (`#280` / `#388`).

```bash
finsim register --id my-bank --name "My Bank" --base-url http://localhost:9100 \
  --capabilities ACCOUNT_DEBIT,ACCOUNT_CREDIT,STATUS_QUERY
finsim institutions                  # list
finsim institutions --id my-bank     # show one
finsim institutions status --id my-bank --status SUSPENDED
finsim institutions status --id my-bank --status ACTIVE
finsim join --network sandbox --institution my-bank
finsim networks --id sandbox
finsim networks create --id custom-net --name "Custom Network" --currencies USD,EUR
finsim networks remove-member --network sandbox --institution my-bank
finsim directory --network sandbox   # participant directory discovery
finsim networks --id sandbox --directory   # requires non-blank --id (#169)
```

The CLI talks to `http://localhost:8080` by default. Use `--finsim <url>` or the `FINSIM_URL` environment variable to change it. Output is the JSON FinSim returns; failures print the HTTP status and body to stderr and exit with code 1.

## Seed data

At startup, Spring Boot runs `RegistrySeeder` to create the `sandbox` network and add its configured participants. The API calls each participant at its registered address. In Compose, `localhost` inside the API container points back to the API container itself.

| Participant | API running on the host (default profile) | API running in Compose (`docker` profile) |
| --- | --- | --- |
| `bank-a` | `http://localhost:9001` | `http://bank-a:9001` |
| `bank-b` | `http://localhost:9002` | `http://bank-b:9002` |
| `atm-01` | Not seeded | `http://atm-01:9005` |

The CLI can still reach the API at `http://localhost:8080` through the published port. Seeding preserves existing institution definitions. If you switch profiles while reusing a database, check `finsim institutions` for stale addresses before running a payment.

Configure participants under `finsim.registry.seed`. The following excerpt shows one bank. See the full [default](../finsim-api/src/main/resources/application.yml) and [Docker](../finsim-api/src/main/resources/application-docker.yml) settings.

```yaml
finsim:
  registry:
    seed:
      enabled: true
      institutions:
        - id: bank-a
          name: Bank A (sample, Java)
          type: BANK
          base-url: http://bank-a:9001
          capabilities: [ACCOUNT_DEBIT, ACCOUNT_CREDIT, STATUS_QUERY]
```

Set `finsim.registry.seed.enabled: false` to skip startup seeding. Existing records remain in the database.

## Base URL safety (SSRF)

Institution URLs are attacker-controllable input, so they are validated by `BaseUrlValidator` at registration:

- Only `http` and `https`; no credentials, query strings, or fragments in the URL.
- Trailing dots on hostnames (e.g. `localhost.`) are normalized to prevent fully qualified domain name (FQDN) filter bypasses.
- Link-local addresses (including the cloud instance metadata address `169.254.169.254`), unspecified addresses (`0.0.0.0`), and IPv6 link-local (`fe80::/10`) are **always** rejected.
- Alternative IPv4 representations (dword/integer, 2/3-octet short-form, octal, hex) and IPv4-mapped IPv6 literals (`::ffff:a.b.c.d`) are parsed and evaluated against link-local and loopback rules without issuing external DNS queries.
- Non-canonical IP formats and invalid numeric hostnames (such as numeric TLDs) are strictly rejected.
- With `finsim.registry.allow-private-addresses: false`, loopback (`127.0.0.0/8`, `::1`), private RFC 1918 ranges, carrier-grade NAT (`100.64.0.0/10`), IPv6 unique local (`fc00::/7`), and `localhost` (including `*.localhost`) are rejected too unless the exact hostname is listed in `finsim.registry.internal-hosts` (`FINSIM_REGISTRY_INTERNAL_HOSTS`, defaulted to `bank-a,bank-b,atm-01` under the `docker` profile). The default for `allow-private-addresses` is `true` for local development and `false` under the `prod` profile.

`BaseUrlValidator` evaluates literal addresses and URL syntax at registration time without issuing external DNS queries. When FinSim executes outbound HTTP calls, `ParticipantClient.validateTargetSafety` resolves all host addresses via `InetAddress.getAllByName` and enforces the same shared `IpAddressSupport` rules (including unconditional link-local/metadata blocking, private/ULA/CGNAT blocking, and the `internal-hosts` allowlist).

## Routing check

`Registry.requireRoutable(networkId, institutionId, capability)` is invoked by `TransferOrchestrator` before sending an outbound payment leg. If routing validation fails, it raises `NOT_A_MEMBER` or `CAPABILITY_NOT_SUPPORTED`, which `TransferOrchestrator` records as a rejected transfer stage with domain reason code `CAPABILITY_NOT_SUPPORTED` or `ROUTING_ERROR`.

## Not built yet

Per-institution credentials and configurable schemes. (Participant contract verification is available via `finsim verify --url <url>`, closed #25; dynamic participant directory discovery is available via `GET /api/v1/networks/{networkId}/directory`, closed #31).
