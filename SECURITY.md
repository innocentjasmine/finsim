# Security Policy

FinSim is a synthetic testing environment. It must never handle real funds, real card numbers, or real personal data. Even so, vulnerabilities in the platform (for example authentication bypass, injection, SSRF, tenant isolation, or anything that lets one participant affect another) are taken seriously.

## Supported versions

FinSim is pre-alpha. Only the `main` branch is supported.

## Deployment Boundary

FinSim has no user accounts or role-based access control. It is designed as a local development and testing sandbox, and local development keeps every endpoint open so it stays zero-friction.

### Admin & simulation-control guards in hosted `prod` deployments

The `prod` profile (`application-prod.yml`, used by `docker-compose.prod.yml`) guards mutating administrative routes ([#177](https://github.com/mhnuk2007/finsim/issues/177)) and simulation-control mutations ([#173](https://github.com/mhnuk2007/finsim/issues/173), [ADR 0003](docs/adr/0003-virtual-clock-api-and-control-guard.md)):

| Toggle (env var) | Local default | `prod` default | Routes |
| --- | --- | --- | --- |
| `finsim.platform.admin-enabled` (`FINSIM_PLATFORM_ADMIN_ENABLED`) | `true` | `false` | `POST /api/v1/networks`, `POST /api/v1/institutions`, `PATCH /api/v1/institutions/{id}`, `POST /api/v1/networks/{networkId}/members`, `DELETE /api/v1/networks/{networkId}/members/{institutionId}` |
| `finsim.platform.fault-injection-enabled` (`FINSIM_PLATFORM_FAULT_INJECTION_ENABLED`) | `true` | `false` | `POST /api/v1/faults`, `DELETE /api/v1/faults`, `DELETE /api/v1/faults/{faultId}` |
| `finsim.simulation.control-enabled` (`FINSIM_SIMULATION_CONTROL_ENABLED`) | `true` | `false` | `POST /api/v1/clock/advance`, `POST /api/v1/simulations/snapshots`, `POST /api/v1/simulations/snapshots/{snapshotId}/restore`, `POST /api/v1/simulations/reset` (`403 SIMULATION_CONTROL_DISABLED`) |

When an admin toggle (`finsim.platform.*`) is `false`, its routes return `403` with error code `ADMIN_DISABLED` unless the request sends `Authorization: Bearer <token>` matching `finsim.platform.admin-token` (`FINSIM_ADMIN_TOKEN`). The token is optional, must be at least 32 characters, is compared in constant time, and is never logged. Mutating virtual-clock and simulation-lifecycle routes are controlled solely by `finsim.simulation.control-enabled` and return `403 SIMULATION_CONTROL_DISABLED` when disabled. Read-only `GET` routes are never guarded.

### What is still open

The admin guard is not authentication. In hosted `prod` deployments these remain reachable by anyone who can reach the API:

- Synthetic transfer, resolve, and ATM withdrawal routes, which write to the shared database. Hosted-demo transfer rate limits and retention are tracked in [#281](https://github.com/mhnuk2007/finsim/issues/281).
- Fault injection, if an operator sets `FINSIM_PLATFORM_FAULT_INJECTION_ENABLED=true` for an interactive sandbox.

Treat a public instance as a disposable shared sandbox, or restrict it to trusted networks. See the [Oracle Cloud deployment guide](docs/deployment-oracle-cloud.md) for the recommended settings.

## Reporting a vulnerability

Please **do not** open a public issue.

Report privately through GitHub: <https://github.com/mhnuk2007/finsim/security/advisories/new>

Include what you found, how to reproduce it, and the impact you expect. We aim to acknowledge reports within a few days and to agree on a fix and disclosure timeline with you.

## Scope reminder

If you find real credentials, card numbers, or personal data anywhere in the repository, report it the same way so it can be removed.
