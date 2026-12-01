# Final engineering summary

| | |
|---|---|
| Run | `greenfield-20261201-103018-777` |
| Scenario | GREENFIELD: Link health monitoring (new bounded context) |
| Autonomy | GUARDED |
| Build validation | PARSE |
| Version bump | MINOR |

## 1. Plan and rationale

Deliver: Link health monitoring for short-link destinations.

Intents: [LINK_HEALTH]. Impact risk: HIGH. Tasks executed in waves [[LH-T1], [LH-T2], [LH-T3], [LH-T4]].

- **ADR-LH-1**: B: new link_health table (one row per code, upserted) _(No write contention with redirects/click counters; additive migration; orphan rows possible after a link is deleted (acceptable, tiny).)_
- **ADR-LH-2**: B: HEAD with 5s timeout, concurrency 4, redirects not followed _(Some servers mishandle HEAD; 405 is treated as reachable to avoid false BROKEN results.)_
- **ADR-REVIEW-1**: Apply reviewer constraint: enable SSRF guard: never probe private/loopback/link-local destinations _(Design version superseded; downstream stages consume the new version only)_

## 2. Artifacts

| Artifact | Version | Produced by | Derived from |
|---|---|---|---|
| `requirements` | v1 | requirements |  |
| `codebase-index` | v1 | codebase-index |  |
| `impact` | v1 | impact-analysis | requirements@v1, codebase-index@v1 |
| `design` | v2 | architecture | requirements@v1, impact@v1 |
| `plan` | v1 | planning | requirements@v1, design@v2 |
| `changes:LH-T1` | v1 | impl:LH-T1 | plan@v1, design@v2 |
| `changes:LH-T2` | v1 | impl:LH-T2 | plan@v1, design@v2 |
| `changes:LH-T3` | v1 | impl:LH-T3 | plan@v1, design@v2 |
| `changes:LH-T4` | v1 | impl:LH-T4 | plan@v1, design@v2 |
| `docs` | v1 | docs | plan@v1, design@v2, requirements@v1 |
| `test-matrix` | v1 | tests | plan@v1, requirements@v1 |
| `validation-report` | v1 | validation | plan@v1, test-matrix@v1, docs@v1 |
| `release-readiness` | v1 | release-readiness | validation-report@v1, design@v2, impact@v1, plan@v1, test-matrix@v1 |

Code changes: `changes.diff` / `release/changes.patch` (12 files). Sandbox: `workspace/`. Evidence: `audit.jsonl` (hash-chained), `lineage.md`, `graph.mmd`, `metrics.json`.

## 3. Risks, trade-offs and validation

| Risk | L | I | Mitigation |
|---|---|---|---|
| R-LH-2 Probing hammers third-party sites | LOW | MEDIUM | 15-minute interval, HEAD only, bounded concurrency |
| R-LH-3 Schema change on shared database | LOW | MEDIUM | Additive CREATE TABLE IF NOT EXISTS; no existing table altered |
| R-X-2 Code drift between analysis and implementation | LOW | MEDIUM | Anchored edits fail loudly; whitespace-tolerant fallback; full rollback |
| R-LH-1 SSRF via server-side probing | LOW | HIGH | MITIGATED: private/local addresses skipped, redirects not followed |

### Validation: PASSED

| Check | Result | Details |
|---|---|---|
| java-syntax | pass | parsed 28 files |
| maven-build-and-tests | skipped | Skipped (build mode PARSE): run with --build maven to compile and execute the test suite |
| policy-rescan | pass | No blocking findings in added lines |
| acceptance-traceability | pass | Every acceptance criterion has at least one test |
| plan-completion | pass | All planned tasks applied |
| hygiene | pass | No conflict markers / agent TODOs |

### Traceability

| AC | Criterion | Tests |
|---|---|---|
| LH-AC1 | 2xx/3xx responses are HEALTHY; 401/403/405/429 count as reachable; other 4xx/5xx are BROKEN; network errors are UNREACHABLE | LinkHealthClassifierTest.java#classifiesHttpStatuses<br/>LinkHealthClassifierTest.java#networkErrorsAreUnreachable<br/>LinkHealthClassifierTest.java#privateAndLocalHostsAreNeverProbed |
| LH-AC2 | GET /api/v1/urls/{code}/health returns UNCHECKED for a link that was never probed | LinkHealthApiIntegrationTest.java#neverProbedLinkIsUnchecked |
| LH-AC3 | On-demand check records a result and returns it | LinkHealthApiIntegrationTest.java#onDemandCheckRecordsResult |
| LH-AC4 | GET /api/v1/link-health/report returns totals per status | LinkHealthApiIntegrationTest.java#reportReturnsTotals |

## 4. Human oversight

| Decision | Stage | Summary | Actor |
|---|---|---|---|
| DEC-4 APPROVAL | architecture | Rejected OUTPUT_REVIEW APR-1 | principal-engineer (scripted) (SCRIPTED) |
| DEC-8 APPROVAL | architecture | Approved OUTPUT_REVIEW APR-2 | principal-engineer (scripted) (SCRIPTED) |
| DEC-10 APPROVAL | impl:LH-T1 | Approved PROTECTED_CHANGE APR-3 | dba (scripted) (SCRIPTED) |
| DEC-11 APPROVAL | release-readiness | Approved RELEASE_SIGNOFF APR-4 | release-manager (scripted) (SCRIPTED) |

## 5. Assumptions

- Probing every 15 minutes is fresh enough for dashboards
- HEAD is supported by most destinations

## 6. Limitations

- Out of scope: Alerting / notifications on broken links
- Out of scope: Historical health time series
- Tests were generated and traced but NOT executed in this run (build mode PARSE); run with `--build maven` before merging.
- Code synthesis used none (deterministic playbook mode).

## 7. Reliability metrics (at summary time)

```json
{
  "endToEndLatencyMs": 714,
  "humanWaitMs": 0,
  "agentLatencyMs": 714,
  "stageExecutions": 13,
  "stageSuccesses": 13,
  "stageFailures": 0,
  "stageSuccessRate": 1.0,
  "retries": 0,
  "retryRate": 0.0,
  "fallbacks": 0,
  "rollbacks": 0,
  "remediationCycles": 0,
  "replans": 1,
  "approvalsRequested": 4,
  "approvalsRejected": 1,
  "policyViolations": 0,
  "incidentsRecovered": 0,
  "incidentsUnrecovered": 0,
  "mttrMs": null,
  "stageLatency": {
    "requirements": {
      "p50Ms": 42,
      "count": 1,
      "p95Ms": 42
    },
    "codebase-index": {
      "p50Ms": 98,
      "count": 1,
      "p95Ms": 98
    },
    "impact-analysis": {
      "p50Ms": 44,
      "count": 1,
      "p95Ms": 44
    },
    "architecture": {
      "p50Ms": 2,
      "count": 1,
      "p95Ms": 2
    },
    "planning": {
      "p50Ms": 2,
      "count": 1,
      "p95Ms": 2
    },
    "impl": {
      "p50Ms": 2,
      "count": 4,
      "p95Ms": 4
    },
    "docs": {
      "p50Ms": 11,
      "count": 1,
      "p95Ms": 11
    },
    "tests": {
      "p50Ms": 11,
      "count": 1,
      "p95Ms": 11
    },
    "validation": {
      "p50Ms": 400,
      "count": 1,
      "p95Ms": 400
    },
    "release-readiness": {
      "p50Ms": 31,
      "count": 1,
      "p95Ms": 31
    }
  }
}
```
