# Final engineering summary

| | |
|---|---|
| Run | `ambiguous-20261201-103020-985` |
| Scenario | AMBIGUOUS: "Make it more secure and faster for enterprise" |
| Autonomy | GUARDED |
| Build validation | PARSE |
| Version bump | MINOR |

## 1. Plan and rationale

Deliver: Block shortening of private, loopback and cloud-metadata addresses; Fix: client IP spoofing via X-Forwarded-For (rate-limit bypass, analytics poisoning); Negative cache for unknown short codes.

Intents: [SSRF_GUARD, TRUSTED_PROXY, NEGATIVE_CACHE]. Impact risk: MEDIUM. Tasks executed in waves [[SG-T1, TP-T1, TP-T2, NC-T1], [TP-T3]].

- **ADR-SG-1**: B for this iteration; A is required for any future server-side fetch feature _(Hostnames that resolve to private IPs are not blocked (documented limitation).)_
- **ADR-TP-1**: C, with an empty default (secure by default) _(Deployments behind a load balancer must set app.trusted-proxies, otherwise all clients share the LB IP bucket.)_
- **ADR-NC-1**: B: simplest correct option for a single instance _(Multi-instance: a miss cached on node B may hide a link created on node A for up to 30s (TTL bound). Move to a shared cache / pub-sub invalidation when scaling out.)_

## 2. Artifacts

| Artifact | Version | Produced by | Derived from |
|---|---|---|---|
| `requirements` | v2 | requirements |  |
| `codebase-index` | v1 | codebase-index |  |
| `impact` | v2 | impact-analysis | requirements@v2, codebase-index@v1 |
| `design` | v2 | architecture | requirements@v2, impact@v2 |
| `plan` | v2 | planning | requirements@v2, design@v2 |
| `changes:TP-T1` | v1 | impl:TP-T1 | plan@v2, design@v2 |
| `changes:TP-T2` | v1 | impl:TP-T2 | plan@v2, design@v2 |
| `changes:SG-T1` | v1 | impl:SG-T1 | plan@v2, design@v2 |
| `changes:NC-T1` | v1 | impl:NC-T1 | plan@v2, design@v2 |
| `changes:TP-T3` | v1 | impl:TP-T3 | plan@v2, design@v2 |
| `test-matrix` | v1 | tests | plan@v2, requirements@v2 |
| `docs` | v1 | docs | plan@v2, design@v2, requirements@v2 |
| `validation-report` | v1 | validation | plan@v2, test-matrix@v1, docs@v1 |
| `release-readiness` | v1 | release-readiness | validation-report@v1, design@v2, impact@v2, plan@v2, test-matrix@v1 |

Code changes: `changes.diff` / `release/changes.patch` (14 files). Sandbox: `workspace/`. Evidence: `audit.jsonl` (hash-chained), `lineage.md`, `graph.mmd`, `metrics.json`.

## 3. Risks, trade-offs and validation

| Risk | L | I | Mitigation |
|---|---|---|---|
| R-SG-1 Existing links to internal hosts keep working | LOW | LOW | Validation applies to new/updated links; a one-off report query can list existing ones |
| R-TP-1 Behind an LB without config, all users share one rate-limit bucket | MEDIUM | MEDIUM | Release note + config documented; health of 429 rate monitored after deploy |
| R-NC-1 Stale miss across instances for up to 30s after creation | MEDIUM | LOW | TTL bounded; documented; shared-cache invalidation when scaling out |
| R-X-2 Code drift between analysis and implementation | LOW | MEDIUM | Anchored edits fail loudly; whitespace-tolerant fallback; full rollback |

### Validation: PASSED

| Check | Result | Details |
|---|---|---|
| java-syntax | pass | parsed 25 files |
| maven-build-and-tests | skipped | Skipped (build mode PARSE): run with --build maven to compile and execute the test suite |
| policy-rescan | pass | No blocking findings in added lines |
| acceptance-traceability | pass | Every acceptance criterion has at least one test |
| plan-completion | pass | All planned tasks applied |
| hygiene | pass | No conflict markers / agent TODOs |

### Traceability

| AC | Criterion | Tests |
|---|---|---|
| SG-AC1 | Private, loopback, link-local and metadata hosts are classified as private | UrlValidatorSsrfTest.java#privateHostsAreDetected |
| SG-AC2 | Public hosts and IPs are allowed | UrlValidatorSsrfTest.java#publicHostsAreAllowed |
| SG-AC3 | POST /api/v1/urls with http://169.254.169.254/... returns 400 | UrlValidatorSsrfTest.java#apiRejectsMetadataAddress |
| TP-AC1 | A spoofed X-Forwarded-For from an untrusted peer is ignored | ClientIpResolutionTest.java#spoofedHeaderFromUntrustedPeerIsIgnored |
| TP-AC2 | Behind a trusted proxy, the right-most untrusted X-Forwarded-For hop is used | ClientIpResolutionTest.java#rightMostUntrustedHopIsUsedBehindTrustedProxy |
| TP-AC3 | Rotating X-Forwarded-For values no longer bypasses the write rate limit | RateLimitSpoofingIntegrationTest.java#rotatingForwardedForDoesNotBypassRateLimit |
| NC-AC1 | A code that 404'd and is then created redirects immediately (no stale miss) | NegativeCacheIntegrationTest.java#creatingALinkInvalidatesTheCachedMiss |
| NC-AC2 | Repeated requests for an unknown code are served from the miss cache (cache hit metric > 0) | NegativeCacheIntegrationTest.java#repeatedMissesAreServedFromCache |

## 4. Human oversight

| Decision | Stage | Summary | Actor |
|---|---|---|---|
| DEC-1 CLARIFICATION | requirements | Approved CLARIFICATION APR-1 answers={Q-SEC=a, Q-PERF=a; p99 redirect latency < 50ms under scanner traffic, Q-SCOPE=c} | demo-reviewer (scripted) (SCRIPTED) |
| DEC-6 AMENDMENT | requirements | Requirement amended mid-flight | security-review (scripted) |
| DEC-12 APPROVAL | impl:TP-T1 | Approved PROTECTED_CHANGE APR-2 | platform-owner (scripted) (SCRIPTED) |
| DEC-13 APPROVAL | release-readiness | Approved RELEASE_SIGNOFF APR-3 | release-manager (scripted) (SCRIPTED) |

## 5. Assumptions

- No legitimate use case shortens internal addresses
- The deployment knows its load balancer IPs
- Single application instance (or tolerance of a 30s cross-instance window)

## 6. Limitations

- Out of scope: Enterprise features beyond the selected items (SSO, multi-tenancy): follow-up epic
- Out of scope: DNS-resolving validation
- Out of scope: Re-validation of existing links
- Out of scope: CIDR ranges in app.trusted-proxies (exact IPs only in this iteration)
- Out of scope: Distributed cache invalidation
- Tests were generated and traced but NOT executed in this run (build mode PARSE); run with `--build maven` before merging.
- Code synthesis used none (deterministic playbook mode).

## 7. Reliability metrics (at summary time)

```json
{
  "endToEndLatencyMs": 941,
  "humanWaitMs": 0,
  "agentLatencyMs": 941,
  "stageExecutions": 18,
  "stageSuccesses": 18,
  "stageFailures": 0,
  "stageSuccessRate": 1.0,
  "retries": 0,
  "retryRate": 0.0,
  "fallbacks": 0,
  "rollbacks": 0,
  "remediationCycles": 0,
  "replans": 3,
  "approvalsRequested": 3,
  "approvalsRejected": 0,
  "policyViolations": 0,
  "incidentsRecovered": 0,
  "incidentsUnrecovered": 0,
  "mttrMs": null,
  "stageLatency": {
    "requirements": {
      "count": 2,
      "p95Ms": 64,
      "p50Ms": 6
    },
    "codebase-index": {
      "count": 1,
      "p95Ms": 97,
      "p50Ms": 97
    },
    "impact-analysis": {
      "count": 2,
      "p95Ms": 69,
      "p50Ms": 52
    },
    "architecture": {
      "count": 2,
      "p95Ms": 3,
      "p50Ms": 3
    },
    "planning": {
      "count": 2,
      "p95Ms": 3,
      "p50Ms": 1
    },
    "impl": {
      "count": 5,
      "p95Ms": 12,
      "p50Ms": 10
    },
    "tests": {
      "count": 1,
      "p95Ms": 9,
      "p50Ms": 9
    },
    "docs": {
      "count": 1,
      "p95Ms": 22,
      "p50Ms": 22
    },
    "validation": {
      "count": 1,
      "p95Ms": 445,
      "p50Ms": 445
    },
    "release-readiness": {
      "count": 1,
      "p95Ms": 38,
      "p50Ms": 38
    }
  }
}
```
