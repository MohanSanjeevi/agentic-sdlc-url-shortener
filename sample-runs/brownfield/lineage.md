# Artifact & decision lineage — run brownfield-20261201-103019-716

## Artifact versions

| Artifact | Produced by | Derived from | Hash |
|---|---|---|---|
| `requirements@v1` | requirements | — | `0628c404a310` |
| `codebase-index@v1` | codebase-index | — | `5512bfcdf2cd` |
| `impact@v1` | impact-analysis | requirements@v1, codebase-index@v1 | `b9383e41ddf4` |
| `design@v1` | architecture | requirements@v1, impact@v1 | `da840a3f7d7e` |
| `plan@v1` | planning | requirements@v1, design@v1 | `e020dd93680c` |
| `changes:MC-T2@v1` | impl:MC-T2 | plan@v1, design@v1 | `b153e561fdd0` |
| `changes:MC-T1@v1` | impl:MC-T1 | plan@v1, design@v1 | `74e0f352f6fc` |
| `changes:MC-T3@v1` | impl:MC-T3 | plan@v1, design@v1 | `67f3812cabbe` |
| `test-matrix@v1` | tests | plan@v1, requirements@v1 | `2821b3d0fc63` |
| `docs@v1` | docs | plan@v1, design@v1, requirements@v1 | `f3b18d55b40c` |
| `validation-report@v1` | validation | plan@v1, test-matrix@v1, docs@v1 | `529361beca9d` |
| `changes:MC-T3@v2` | impl:MC-T3 | plan@v1, design@v1 | `ed278fc75394` |
| `validation-report@v2` | validation | plan@v1, test-matrix@v1, docs@v1 | `a4b54c8e78ab` |
| `release-readiness@v1` | release-readiness | validation-report@v2, design@v1, impact@v1, plan@v1, test-matrix@v1 | `959889e7b811` |
| `summary@v1` | summary | requirements@v1, design@v1, plan@v1, impact@v1, validation-report@v2, release-readiness@v1, test-matrix@v1 | `6f80aaa981b0` |

## Decisions

| Id | Stage | Type | Summary | Actor |
|---|---|---|---|---|
| DEC-1 | requirements | REQUIREMENT | Normalized into intents [MAX_CLICKS] | requirements-agent |
| DEC-2 | architecture | DESIGN | ADR-MC-1: C: limited links are read from the database on each redirect; unlimited links keep the cache path | architecture-agent |
| DEC-3 | architecture | APPROVAL | Approved OUTPUT_REVIEW APR-1 | tech-lead (scripted) (SCRIPTED) |
| DEC-4 | planning | PLAN | 3 implementation task(s) in 2 wave(s); 1 test task(s); 1 doc task(s) | planning-agent |
| DEC-5 | impl:MC-T1 | APPROVAL | Approved PROTECTED_CHANGE APR-2 | dba (scripted) (SCRIPTED) |
| DEC-6 | validation | REPLAN | Remediation cycle 1 for [impl:MC-T3] | orchestrator |
| DEC-7 | release-readiness | APPROVAL | Approved RELEASE_SIGNOFF APR-3 | release-manager (scripted) (SCRIPTED) |

## Stage records

| Stage | Status | Executions | Agent | Consumed |
|---|---|---|---|---|
| requirements | SUCCEEDED | 1 | requirements-agent | — |
| codebase-index | SUCCEEDED | 1 | codebase-index-agent | — |
| impact-analysis | SUCCEEDED | 1 | impact-analysis-agent | {requirements=1, codebase-index=1} |
| architecture | SUCCEEDED | 1 | architecture-agent | {requirements=1, impact=1} |
| planning | SUCCEEDED | 1 | planning-agent | {requirements=1, design=1} |
| tests | SUCCEEDED | 2 | test-agent | {plan=1, requirements=1} |
| docs | SUCCEEDED | 2 | documentation-agent | {plan=1, design=1, requirements=1} |
| validation | SUCCEEDED | 2 | validation-agent | {plan=1, test-matrix=1, docs=1} |
| release-readiness | SUCCEEDED | 1 | release-readiness-agent | {validation-report=2, design=1, impact=1, plan=1, test-matrix=1} |
| summary | SUCCEEDED | 1 | summary-agent | {requirements=1, design=1, plan=1, impact=1, validation-report=2, release-readiness=1, test-matrix=1} |
| impl:MC-T1 | SUCCEEDED | 1 | implementation-agent | {plan=1, design=1} |
| impl:MC-T2 | SUCCEEDED | 1 | implementation-agent | {plan=1, design=1} |
| impl:MC-T3 | SUCCEEDED | 2 | implementation-agent | {plan=1, design=1} |
