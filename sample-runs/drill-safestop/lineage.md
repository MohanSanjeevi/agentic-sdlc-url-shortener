# Artifact & decision lineage — run drill-safestop-20261201-103022-635

## Artifact versions

| Artifact | Produced by | Derived from | Hash |
|---|---|---|---|
| `requirements@v1` | requirements | — | `b1cb2842e128` |
| `codebase-index@v1` | codebase-index | — | `5512bfcdf2cd` |
| `impact@v1` | impact-analysis | requirements@v1, codebase-index@v1 | `b9383e41ddf4` |
| `design@v1` | architecture | requirements@v1, impact@v1 | `6c028c2a3916` |
| `plan@v1` | planning | requirements@v1, design@v1 | `e020dd93680c` |
| `changes:MC-T1@v1` | impl:MC-T1 | plan@v1, design@v1 | `74e0f352f6fc` |

## Decisions

| Id | Stage | Type | Summary | Actor |
|---|---|---|---|---|
| DEC-1 | requirements | REQUIREMENT | Normalized into intents [MAX_CLICKS] | requirements-agent |
| DEC-2 | architecture | DESIGN | ADR-MC-1: C: limited links are read from the database on each redirect; unlimited links keep the cache path | architecture-agent |
| DEC-3 | architecture | APPROVAL | Approved OUTPUT_REVIEW APR-1 | demo-reviewer (scripted) (SCRIPTED) |
| DEC-4 | planning | PLAN | 3 implementation task(s) in 2 wave(s); 1 test task(s); 1 doc task(s) | planning-agent |
| DEC-5 | impl:MC-T1 | APPROVAL | Approved PROTECTED_CHANGE APR-2 | demo-reviewer (scripted) (SCRIPTED) |
| DEC-6 | orchestrator | ROLLBACK | Workspace rolled back to baseline | orchestrator |

## Stage records

| Stage | Status | Executions | Agent | Consumed |
|---|---|---|---|---|
| requirements | SUCCEEDED | 1 | requirements-agent | — |
| codebase-index | SUCCEEDED | 1 | codebase-index-agent | — |
| impact-analysis | SUCCEEDED | 1 | impact-analysis-agent | {requirements=1, codebase-index=1} |
| architecture | SUCCEEDED | 1 | architecture-agent | {requirements=1, impact=1} |
| planning | SUCCEEDED | 1 | planning-agent | {requirements=1, design=1} |
| tests | PENDING | 0 | — | — |
| docs | PENDING | 0 | — | — |
| validation | PENDING | 0 | — | — |
| release-readiness | PENDING | 0 | — | — |
| summary | PENDING | 0 | — | — |
| impl:MC-T1 | ROLLED_BACK | 1 | implementation-agent | {plan=1, design=1} |
| impl:MC-T2 | FAILED | 1 | — | — |
| impl:MC-T3 | PENDING | 0 | — | — |
