# FinSim volunteer maintainer program

Maintainers help contributors ship changes they can explain, test and support. Choose [one area](../MAINTAINERS.md#volunteer-openings) where you can review work independently and help others learn.

These roles are remote, worldwide and unpaid. Plan for about **3–5 hours per week for at least three months**, including a 60-day trial. No degree or formal job title is required.

## Eligibility

Before applying, you should have all of the following.

- **5 meaningful merged pull requests in FinSim**.
- At least 30 days of active participation in FinSim.
- Three substantive technical reviews. Link to feedback that identified a risk, improved a test or clarified a design decision.
- The ability to explain your work in written English, give constructive feedback and follow the [Code of Conduct](../CODE_OF_CONDUCT.md).

External open-source contributions and professional review experience can strengthen your application. Both are optional. If your work is private, describe a review decision without sharing confidential details.

Features, fixes, tests, CI, accessibility work, design records and substantial documentation all count. Typo-only edits, formatting-only changes, automated updates and artificial splits do not. Be prepared to explain your decisions and how you verified them.

## How to apply

Open a [volunteer maintainer application issue](https://github.com/mhnuk2007/finsim/issues/new?template=maintainer-application.yml) titled **Volunteer maintainer application — area — @username**. Share public work links only. Keep personal contact details and private reports out of the issue.

The form asks for:

```markdown
- GitHub username and preferred area
- Five merged FinSim PRs
- Optional external PRs grouped by project, or a short example of professional review experience
- Three technical review links
- One decision you made, the trade-off and how you tested it
- Weekly availability and expected commitment
- One improvement you would lead in your first 60 days
```

An existing maintainer checks the evidence and may nominate you in the same issue. Meeting the minimums makes you eligible for consideration. Selection also depends on review quality, collaboration and project needs.

We may onboard one or two associate maintainers at a time, depending on sponsor capacity. If you are not selected, we will give you constructive written feedback on what to work on. You can reapply later.

## First 60 days

As an associate maintainer, work with a sponsoring maintainer to triage issues, review PRs and mentor contributors. Agree on a small area of responsibility and a concrete improvement at the start. The sponsor handles merges during the trial.

For example, when reviewing a lost bank reply, ask what evidence distinguishes a confirmed rejection from an unknown outcome. Check that replaying the same key cannot debit the account twice and that the test uses synthetic data.

At the end of the trial, the sponsor summarizes the work and recommends appointment or further development. The lead records the decision under [Governance](../GOVERNANCE.md#appointments-and-transitions). Appointed maintainers receive public recognition, responsibility for their area and a voice in architecture decisions.

## Getting started

If you are still building experience, follow the [contribution guide](../CONTRIBUTING.md), choose a [help wanted issue](https://github.com/mhnuk2007/finsim/issues?q=is%3Aissue+is%3Aopen+label%3A%22help+wanted%22) or review a pull request. A useful first review explains how to reproduce a problem and suggests a regression test.
