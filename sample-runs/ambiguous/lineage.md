# Artifact & decision lineage — run ambiguous-20261201-103020-985

## Artifact versions

| Artifact | Produced by | Derived from | Hash |
|---|---|---|---|
| `requirements@v1` | requirements | — | `31b7bb215860` |
| `codebase-index@v1` | codebase-index | — | `218f87ee538f` |
| `impact@v1` | impact-analysis | requirements@v1, codebase-index@v1 | `b85735d56dee` |
| `design@v1` | architecture | requirements@v1, impact@v1 | `3b52cfb9f51b` |
| `plan@v1` | planning | requirements@v1, design@v1 | `09e527b08522` |
| `requirements@v2` | requirements | — | `18cc8f412fcd` |
| `impact@v2` | impact-analysis | requirements@v2, codebase-index@v1 | `15de3d0721ae` |
| `design@v2` | architecture | requirements@v2, impact@v2 | `a52fc21f42fc` |
| `plan@v2` | planning | requirements@v2, design@v2 | `1b35f76bbc7c` |
| `changes:TP-T1@v1` | impl:TP-T1 | plan@v2, design@v2 | `1a3e46cbc586` |
| `changes:TP-T2@v1` | impl:TP-T2 | plan@v2, design@v2 | `a21c5724b857` |
| `changes:SG-T1@v1` | impl:SG-T1 | plan@v2, design@v2 | `17aa0dad2182` |
| `changes:NC-T1@v1` | impl:NC-T1 | plan@v2, design@v2 | `ad0b6eb6ab8d` |
| `changes:TP-T3@v1` | impl:TP-T3 | plan@v2, design@v2 | `680e9f022e4f` |
| `test-matrix@v1` | tests | plan@v2, requirements@v2 | `cfe76b7f8747` |
| `docs@v1` | docs | plan@v2, design@v2, requirements@v2 | `6ab53c498713` |
| `validation-report@v1` | validation | plan@v2, test-matrix@v1, docs@v1 | `d49dd2a1b25c` |
| `release-readiness@v1` | release-readiness | validation-report@v1, design@v2, impact@v2, plan@v2, test-matrix@v1 | `09b77a7eef6f` |
| `summary@v1` | summary | requirements@v2, design@v2, plan@v2, impact@v2, validation-report@v1, release-readiness@v1, test-matrix@v1 | `0f75eb1c99fb` |

## Decisions

| Id | Stage | Type | Summary | Actor |
|---|---|---|---|---|
| DEC-1 | requirements | CLARIFICATION | Approved CLARIFICATION APR-1 answers={Q-SEC=a, Q-PERF=a; p99 redirect latency < 50ms under scanner traffic, Q-SCOPE=c} | demo-reviewer (scripted) (SCRIPTED) |
| DEC-2 | requirements | REQUIREMENT | Normalized into intents [TRUSTED_PROXY, NEGATIVE_CACHE] | requirements-agent |
| DEC-3 | architecture | DESIGN | ADR-TP-1: C, with an empty default (secure by default) | architecture-agent |
| DEC-4 | architecture | DESIGN | ADR-NC-1: B: simplest correct option for a single instance | architecture-agent |
| DEC-5 | planning | PLAN | 4 implementation task(s) in 2 wave(s); 2 test task(s); 2 doc task(s) | planning-agent |
| DEC-6 | requirements | AMENDMENT | Requirement amended mid-flight | security-review (scripted) |
| DEC-7 | requirements | REQUIREMENT | Normalized into intents [SSRF_GUARD, TRUSTED_PROXY, NEGATIVE_CACHE] | requirements-agent |
| DEC-8 | architecture | DESIGN | ADR-SG-1: B for this iteration; A is required for any future server-side fetch feature | architecture-agent |
| DEC-9 | architecture | DESIGN | ADR-TP-1: C, with an empty default (secure by default) | architecture-agent |
| DEC-10 | architecture | DESIGN | ADR-NC-1: B: simplest correct option for a single instance | architecture-agent |
| DEC-11 | planning | PLAN | 5 implementation task(s) in 2 wave(s); 3 test task(s); 3 doc task(s) | planning-agent |
| DEC-12 | impl:TP-T1 | APPROVAL | Approved PROTECTED_CHANGE APR-2 | platform-owner (scripted) (SCRIPTED) |
| DEC-13 | release-readiness | APPROVAL | Approved RELEASE_SIGNOFF APR-3 | release-manager (scripted) (SCRIPTED) |

## Stage records

| Stage | Status | Executions | Agent | Consumed |
|---|---|---|---|---|
| requirements | SUCCEEDED | 2 | requirements-agent | — |
| codebase-index | SUCCEEDED | 1 | codebase-index-agent | — |
| impact-analysis | SUCCEEDED | 2 | impact-analysis-agent | {requirements=2, codebase-index=1} |
| architecture | SUCCEEDED | 2 | architecture-agent | {requirements=2, impact=2} |
| planning | SUCCEEDED | 2 | planning-agent | {requirements=2, design=2} |
| tests | SUCCEEDED | 1 | test-agent | {plan=2, requirements=2} |
| docs | SUCCEEDED | 1 | documentation-agent | {plan=2, design=2, requirements=2} |
| validation | SUCCEEDED | 1 | validation-agent | {plan=2, test-matrix=1, docs=1} |
| release-readiness | SUCCEEDED | 1 | release-readiness-agent | {validation-report=1, design=2, impact=2, plan=2, test-matrix=1} |
| summary | SUCCEEDED | 1 | summary-agent | {requirements=2, design=2, plan=2, impact=2, validation-report=1, release-readiness=1, test-matrix=1} |
| impl:TP-T1 | SUCCEEDED | 1 | implementation-agent | {plan=2, design=2} |
| impl:TP-T2 | SUCCEEDED | 1 | implementation-agent | {plan=2, design=2} |
| impl:TP-T3 | SUCCEEDED | 1 | implementation-agent | {plan=2, design=2} |
| impl:NC-T1 | SUCCEEDED | 1 | implementation-agent | {plan=2, design=2} |
| impl:SG-T1 | SUCCEEDED | 1 | implementation-agent | {plan=2, design=2} |
