# 0001 — Record architecture decisions as ADRs in the repository

- **Status:** accepted
- **Date:** 2026-12-17
- **Step:** 0.1 Repository bootstrap

## Context

This project is built step by step by an AI coding agent, with the owner reviewing. Many decisions are
fixed in [BUILD_PLAN.md §2](../../BUILD_PLAN.md#2-architecture-decisions-fixed). Others come up during
the build: a library does not support Spring Boot 4 yet, a step leaves a trade-off open, or an AWS
service choice affects cost. If those decisions live only in chat transcripts or commit messages, the
reasons are lost, and a later session (human or agent) may undo them by accident.

## Options considered

| Option | Pros | Cons |
|---|---|---|
| A. ADRs in `docs/adr/` (Markdown, numbered) | Versioned with the code, reviewed in the same PR, readable without tools | Needs the discipline to write one |
| B. Notes only in the BUILD_PLAN tracker | Already exists | One line per decision: no context or rejected options |
| C. External wiki / issue tracker | Rich editing | Drifts from the code, invisible to the agent |

## Decision

Every decision not already fixed in BUILD_PLAN §2 gets a short ADR in `docs/adr/NNNN-title.md`, written
from [the template](0000-template.md), plus a one-line entry in the tracker's decisions log. ADRs are
never rewritten after acceptance: a changed decision gets a new ADR that marks the old one
"superseded by NNNN".

## Consequences

- The reasons behind a choice can be found next to the code, with links to the docs that informed it.
- Agents must read the relevant ADRs before changing an area (BUILD_PLAN §0 rule 13).
- Small, obvious choices (formatting, naming) do not need an ADR; the threshold is "would a future
  reader ask why?".

## Learn more

- Michael Nygard, [Documenting Architecture Decisions](https://cognitect.com/blog/2011/11/15/documenting-architecture-decisions)
- [adr.github.io](https://adr.github.io/): formats and tooling
