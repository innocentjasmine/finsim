# FinSim governance

FinSim is maintainer-led. The [maintainer roster](MAINTAINERS.md) lists current responsibilities and volunteer openings.

## Roles

- **Contributors** report issues, submit changes, review work and support other users.
- **Associate maintainers** triage issues and review changes with a sponsor during a 60-day trial. They have no independent merge or voting authority.
- **Maintainers** review and merge changes in their assigned areas, mentor contributors and participate in design decisions. They aim to respond within a few days and arrange coverage when unavailable.
- **The lead maintainer** coordinates the roadmap, resolves disagreements and owns releases until a steering group exists. The lead retains repository administration, branch protection and control of deployment credentials.

Everyone follows the [Code of Conduct](CODE_OF_CONDUCT.md) and [contribution guide](CONTRIBUTING.md).

## Appointments and transitions

1. Candidates apply under the [volunteer program](docs/maintainer-program.md). An existing maintainer may nominate a consenting candidate in a public issue and offer to sponsor them. Candidates who are not selected receive written feedback and may reapply.
2. The lead considers objections and confirms the trial, recording its scope and start date. The roster identifies the associate and sponsor.
3. After 60 days, the sponsor reports on technical judgment, reliability and collaboration. The lead addresses outstanding objections and records the appointment or explains what further experience is needed. Update the roster and permissions to match the decision.

Maintainers can step down at any time. After six months of inactivity, maintainers move to emeritus status and may return on request. The lead removes unused access and confirms responsibilities on return.

The lead may suspend access immediately to protect the project. For removal, the lead reviews the concern, gives the maintainer an opportunity to respond and records the outcome without exposing private reports. Follow the [security policy](SECURITY.md) and conduct reporting procedures for sensitive matters.

## How decisions are made

- **Everyday changes** require one maintainer approval and passing CI. Follow the contribution guide for issue reservations, testing and commit sign-off.
- **Architecture decisions** require an [ADR](CONTRIBUTING.md#when-you-need-an-adr) for contract, state machine, module boundary or locked-rule changes. Allow at least seven days for public comment before approval.
- **ADR approval** rests with the lead until two or more other active maintainers are in place. At that point, maintainers decide by majority vote, with the lead breaking ties.
- **Roadmap changes** start in a public issue labeled `roadmap`. The lead decides after discussion.
- **Disagreements** should be discussed in the relevant thread. Where no vote is prescribed, the lead resolves outstanding disagreements and records the reasoning.

## Versioning and stability

- The `finsim/v1` contract is versioned independently of the platform.
- Until `1.0`, breaking changes can happen but require an ADR and a changelog entry.
- After `1.0`, the contract follows a deprecation policy with an overlap period for the previous version.

## Licensing and ownership

- Code is licensed under **Apache License 2.0**.
- Contributions are accepted under the same license, certified by DCO sign-off. There is no CLA, and copyright stays with the contributors.
- The project name and logo may be used to refer to the project accurately. Forks should use a different name if they diverge significantly. (TODO: confirm name availability and decide on trademark registration before launch.)

## Funding and money

If the project accepts sponsorship (for example via GitHub Sponsors or Open Collective), funds will be spent on project needs such as infrastructure, CI, and maintainer time, and reported publicly. Sponsors do not get decision rights.

## Changing this document

Changes to governance are proposed as a pull request and need approval from the lead maintainer after a 7-day comment period.
