# Final engineering summary

| | |
|---|---|
| Run | `brownfield-20261201-103019-716` |
| Scenario | BROWNFIELD: Per-link click limit (maxClicks) on the existing service |
| Autonomy | GUARDED |
| Build validation | PARSE |
| Version bump | PATCH |

## 1. Plan and rationale

Deliver: Per-link maximum click limit.

Intents: [MAX_CLICKS]. Impact risk: HIGH. Tasks executed in waves [[MC-T1, MC-T2], [MC-T3]].

- **ADR-MC-1**: C: limited links are read from the database on each redirect; unlimited links keep the cache path _(Limit may be overshot by the clicks of one flush interval under burst load (documented). Unlimited links pay nothing. Option B remains the upgrade path if exactness is required.)_

## 2. Artifacts

| Artifact | Version | Produced by | Derived from |
|---|---|---|---|
| `requirements` | v1 | requirements |  |
| `codebase-index` | v1 | codebase-index |  |
| `impact` | v1 | impact-analysis | requirements@v1, codebase-index@v1 |
| `design` | v1 | architecture | requirements@v1, impact@v1 |
| `plan` | v1 | planning | requirements@v1, design@v1 |
| `changes:MC-T2` | v1 | impl:MC-T2 | plan@v1, design@v1 |
| `changes:MC-T1` | v1 | impl:MC-T1 | plan@v1, design@v1 |
| `changes:MC-T3` | v2 | impl:MC-T3 | plan@v1, design@v1 |
| `test-matrix` | v1 | tests | plan@v1, requirements@v1 |
| `docs` | v1 | docs | plan@v1, design@v1, requirements@v1 |
| `validation-report` | v2 | validation | plan@v1, test-matrix@v1, docs@v1 |
| `release-readiness` | v1 | release-readiness | validation-report@v2, design@v1, impact@v1, plan@v1, test-matrix@v1 |

Code changes: `changes.diff` / `release/changes.patch` (8 files). Sandbox: `workspace/`. Evidence: `audit.jsonl` (hash-chained), `lineage.md`, `graph.mmd`, `metrics.json`.

## 3. Risks, trade-offs and validation

| Risk | L | I | Mitigation |
|---|---|---|---|
| R-MC-1 Overshoot of the limit by up to one flush interval of clicks | MEDIUM | LOW | Documented; option B (atomic conditional update) if exactness becomes a requirement |
| R-MC-2 Schema migration on existing data | LOW | MEDIUM | ALTER TABLE ... ADD COLUMN IF NOT EXISTS, nullable, no backfill |
| R-MC-3 Public record constructors changed (UrlResponse/requests) | MEDIUM | MEDIUM | Impact analysis enumerates every call site; all updated in the same change set |
| R-X-2 Code drift between analysis and implementation | LOW | MEDIUM | Anchored edits fail loudly; whitespace-tolerant fallback; full rollback |

### Validation: PASSED

| Check | Result | Details |
|---|---|---|
| java-syntax | pass | parsed 22 files |
| maven-build-and-tests | skipped | Skipped (build mode PARSE): run with --build maven to compile and execute the test suite |
| policy-rescan | pass | No blocking findings in added lines |
| acceptance-traceability | pass | Every acceptance criterion has at least one test |
| plan-completion | pass | All planned tasks applied |
| hygiene | pass | No conflict markers / agent TODOs |

### Traceability

| AC | Criterion | Tests |
|---|---|---|
| MC-AC1 | A link created with maxClicks=1 redirects once and then returns 410 | MaxClicksIntegrationTest.java#linkStopsRedirectingAfterMaxClicks |
| MC-AC2 | maxClicks is returned in the create/get response | MaxClicksIntegrationTest.java#linkStopsRedirectingAfterMaxClicks |
| MC-AC3 | maxClicks <= 0 is rejected with 400 | MaxClicksIntegrationTest.java#rejectsNonPositiveMaxClicks |
| MC-AC4 | Raising maxClicks via PATCH re-enables an exhausted link | MaxClicksIntegrationTest.java#raisingTheLimitReEnablesTheLink |

## 4. Human oversight

| Decision | Stage | Summary | Actor |
|---|---|---|---|
| DEC-3 APPROVAL | architecture | Approved OUTPUT_REVIEW APR-1 | tech-lead (scripted) (SCRIPTED) |
| DEC-5 APPROVAL | impl:MC-T1 | Approved PROTECTED_CHANGE APR-2 | dba (scripted) (SCRIPTED) |
| DEC-6 REPLAN | validation | Remediation cycle 1 for [impl:MC-T3] | orchestrator |
| DEC-7 APPROVAL | release-readiness | Approved RELEASE_SIGNOFF APR-3 | release-manager (scripted) (SCRIPTED) |

## 5. Assumptions

- Eventual consistency of the limit (one flush interval) is acceptable for marketing links

## 6. Limitations

- Out of scope: Per-visitor limits
- Out of scope: Exact (transactional) enforcement
- Tests were generated and traced but NOT executed in this run (build mode PARSE); run with `--build maven` before merging.
- Code synthesis used none (deterministic playbook mode).

## 7. Reliability metrics (at summary time)

```json
{
  "endToEndLatencyMs": 1073,
  "humanWaitMs": 0,
  "agentLatencyMs": 1073,
  "stageExecutions": 17,
  "stageSuccesses": 15,
  "stageFailures": 2,
  "stageSuccessRate": 0.882,
  "retries": 1,
  "retryRate": 0.059,
  "fallbacks": 0,
  "rollbacks": 0,
  "remediationCycles": 1,
  "replans": 0,
  "approvalsRequested": 3,
  "approvalsRejected": 0,
  "policyViolations": 0,
  "incidentsRecovered": 3,
  "incidentsUnrecovered": 0,
  "mttrMs": 156,
  "stageLatency": {
    "requirements": {
      "count": 1,
      "p50Ms": 48,
      "p95Ms": 48
    },
    "codebase-index": {
      "count": 1,
      "p50Ms": 87,
      "p95Ms": 87
    },
    "impact-analysis": {
      "count": 1,
      "p50Ms": 43,
      "p95Ms": 43
    },
    "architecture": {
      "count": 1,
      "p50Ms": 7,
      "p95Ms": 7
    },
    "planning": {
      "count": 1,
      "p50Ms": 2,
      "p95Ms": 2
    },
    "impl": {
      "count": 5,
      "p50Ms": 11,
      "p95Ms": 13
    },
    "tests": {
      "count": 2,
      "p50Ms": 7,
      "p95Ms": 9
    },
    "docs": {
      "count": 2,
      "p50Ms": 3,
      "p95Ms": 19
    },
    "validation": {
      "count": 2,
      "p50Ms": 80,
      "p95Ms": 417
    },
    "release-readiness": {
      "count": 1,
      "p50Ms": 16,
      "p95Ms": 16
    }
  }
}
```
