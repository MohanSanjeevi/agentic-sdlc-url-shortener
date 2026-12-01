# Artifact & decision lineage — run greenfield-20261201-103018-777

## Artifact versions

| Artifact | Produced by | Derived from | Hash |
|---|---|---|---|
| `requirements@v1` | requirements | — | `75e84ae6ba7b` |
| `codebase-index@v1` | codebase-index | — | `b1e6543122ed` |
| `impact@v1` | impact-analysis | requirements@v1, codebase-index@v1 | `98afc1f30b4f` |
| `design@v1` | architecture | requirements@v1, impact@v1 | `5359ce913b4d` |
| `design@v2` | architecture | requirements@v1, impact@v1 | `d0f718986618` |
| `plan@v1` | planning | requirements@v1, design@v2 | `f30399d88155` |
| `changes:LH-T1@v1` | impl:LH-T1 | plan@v1, design@v2 | `34d59c025e8e` |
| `changes:LH-T2@v1` | impl:LH-T2 | plan@v1, design@v2 | `9fa0b97710e5` |
| `changes:LH-T3@v1` | impl:LH-T3 | plan@v1, design@v2 | `b5c8cb7b5fc2` |
| `changes:LH-T4@v1` | impl:LH-T4 | plan@v1, design@v2 | `ad2936847c4f` |
| `docs@v1` | docs | plan@v1, design@v2, requirements@v1 | `47b5e4c69d68` |
| `test-matrix@v1` | tests | plan@v1, requirements@v1 | `3f7724118e71` |
| `validation-report@v1` | validation | plan@v1, test-matrix@v1, docs@v1 | `0af090fd3ffd` |
| `release-readiness@v1` | release-readiness | validation-report@v1, design@v2, impact@v1, plan@v1, test-matrix@v1 | `c84db1c19846` |
| `summary@v1` | summary | requirements@v1, design@v2, plan@v1, impact@v1, validation-report@v1, release-readiness@v1, test-matrix@v1 | `066a7fb67404` |

## Decisions

| Id | Stage | Type | Summary | Actor |
|---|---|---|---|---|
| DEC-1 | requirements | REQUIREMENT | Normalized into intents [LINK_HEALTH] | requirements-agent |
| DEC-2 | architecture | DESIGN | ADR-LH-1: B: new link_health table (one row per code, upserted) | architecture-agent |
| DEC-3 | architecture | DESIGN | ADR-LH-2: B: HEAD with 5s timeout, concurrency 4, redirects not followed | architecture-agent |
| DEC-4 | architecture | APPROVAL | Rejected OUTPUT_REVIEW APR-1 | principal-engineer (scripted) (SCRIPTED) |
| DEC-5 | architecture | DESIGN | ADR-LH-1: B: new link_health table (one row per code, upserted) | architecture-agent |
| DEC-6 | architecture | DESIGN | ADR-LH-2: B: HEAD with 5s timeout, concurrency 4, redirects not followed | architecture-agent |
| DEC-7 | architecture | DESIGN | Applied reviewer feedback: enable SSRF guard: never probe private/loopback/link-local destinations | architecture-agent |
| DEC-8 | architecture | APPROVAL | Approved OUTPUT_REVIEW APR-2 | principal-engineer (scripted) (SCRIPTED) |
| DEC-9 | planning | PLAN | 4 implementation task(s) in 4 wave(s); 1 test task(s); 1 doc task(s) | planning-agent |
| DEC-10 | impl:LH-T1 | APPROVAL | Approved PROTECTED_CHANGE APR-3 | dba (scripted) (SCRIPTED) |
| DEC-11 | release-readiness | APPROVAL | Approved RELEASE_SIGNOFF APR-4 | release-manager (scripted) (SCRIPTED) |

## Stage records

| Stage | Status | Executions | Agent | Consumed |
|---|---|---|---|---|
| requirements | SUCCEEDED | 1 | requirements-agent | — |
| codebase-index | SUCCEEDED | 1 | codebase-index-agent | — |
| impact-analysis | SUCCEEDED | 1 | impact-analysis-agent | {requirements=1, codebase-index=1} |
| architecture | SUCCEEDED | 1 | architecture-agent | {requirements=1, impact=1} |
| planning | SUCCEEDED | 1 | planning-agent | {requirements=1, design=2} |
| tests | SUCCEEDED | 1 | test-agent | {plan=1, requirements=1} |
| docs | SUCCEEDED | 1 | documentation-agent | {plan=1, design=2, requirements=1} |
| validation | SUCCEEDED | 1 | validation-agent | {plan=1, test-matrix=1, docs=1} |
| release-readiness | SUCCEEDED | 1 | release-readiness-agent | {validation-report=1, design=2, impact=1, plan=1, test-matrix=1} |
| summary | SUCCEEDED | 1 | summary-agent | {requirements=1, design=2, plan=1, impact=1, validation-report=1, release-readiness=1, test-matrix=1} |
| impl:LH-T1 | SUCCEEDED | 1 | implementation-agent | {plan=1, design=2} |
| impl:LH-T2 | SUCCEEDED | 1 | implementation-agent | {plan=1, design=2} |
| impl:LH-T3 | SUCCEEDED | 1 | implementation-agent | {plan=1, design=2} |
| impl:LH-T4 | SUCCEEDED | 1 | implementation-agent | {plan=1, design=2} |
