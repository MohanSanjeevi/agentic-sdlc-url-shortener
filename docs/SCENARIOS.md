# Scenarios

Each scenario is a JSON file in `scenarios/`. It holds the requirement, and optionally scripted human decisions and fault injection for reproducible demos. With `--interactive`, or through the API, a real person answers instead. All numbers below come from actual runs. The full evidence packs are in `sample-runs/`.

| Scenario | Type | Shows | Result |
|---|---|---|---|
| `greenfield` | New bounded context | Design-review rejection, then re-plan; protected schema approval; parallel tests and docs | COMPLETED |
| `brownfield` | Cross-cutting enhancement on existing code | Impact analysis with call sites and data flows; parallel waves; transient retry; broken build, then targeted remediation (MTTR) | COMPLETED |
| `ambiguous` | Vague request | Clarification checkpoint; normalization; mid-flight amendment, then lineage re-plan and graph re-expansion; autonomy auto-approval | COMPLETED |
| `drill-rollback` | Failure drill | Code drift after analysis: exact anchors fail, fallback fails, then rollback to baseline with an incident report | FAILED_ROLLED_BACK (by design) |
| `drill-safestop` | Failure drill | Agent emits a hard-coded secret: CRITICAL policy breach, safe-stop, in-flight agents drained, rollback | SAFE_STOPPED (by design) |

---

## 1. Greenfield: link health monitoring

> *"Build a new link health monitoring capability: periodically probe each short link's destination, store the latest result, and expose health per link plus a fleet-wide report so operations can find dead links."*

**Understanding.** Intent `LINK_HEALTH` was detected. No vague terms were found (ambiguity score 0). The agent defined 5 functional requirements, 3 NFRs and 4 acceptance criteria.

**Decomposition.** There are 4 implementation tasks in a strict chain:

* `LH-T1` schema
* `LH-T2` entity, repository and classifier
* `LH-T3` prober
* `LH-T4` REST API

These are followed by a test task, `LH-T5` (unit and integration tests), and a doc task, `LH-T6`.

**Orchestration highlights (audit excerpt).**

```
[003] STAGE_STARTED      codebase-index    ┐ parallel
[004] STAGE_STARTED      requirements      ┘
[028] APPROVAL_REQUESTED architecture      APR-1 OUTPUT_REVIEW (risk HIGH)
[029] APPROVAL_REJECTED  architecture      "…SSRF vector. Never probe private, loopback or cloud metadata addresses."
[031] REPLAN             architecture      Re-running architecture with reviewer feedback (review cycle 1)
[035] DECISION           architecture      Applied reviewer feedback: enable SSRF guard …
[039] APPROVAL_GRANTED   architecture      APR-2 OUTPUT_REVIEW
[048] GRAPH_EXPANDED     planning          Implementation nodes [impl:LH-T1 … impl:LH-T4]
[052] APPROVAL_REQUESTED impl:LH-T1        APR-3 PROTECTED_CHANGE: touches [schema.sql]
[078] STAGE_STARTED      tests             ┐ parallel
[079] STAGE_STARTED      docs              ┘
[102] APPROVAL_REQUESTED release-readiness APR-4 RELEASE_SIGNOFF
```

**Lineage.** `design@v2` is derived from `requirements@v1` and `impact@v1`. Every downstream artifact consumed `design@v2`, so the rejected v1 never reached the code. The generated prober contains the guard (`LinkHealthClassifier.isPrivateOrLocalHost`), and the matching test asserts that probing `localhost` returns `SKIPPED`.

**Validation.** All 28 Java files parse; there are no blocking policy findings; every acceptance criterion traces to a test; all 4 tasks were applied; hygiene is clean. The proposed version bump is MINOR.

---

## 2. Brownfield: per-link click limit (`maxClicks`)

> *"Add an optional per-link click limit (maxClicks) … settable at creation and raisable via PATCH."*

**Codebase reasoning (impact analysis, computed from the real code).**

```
Impacted:   ShortUrl, Dtos, UrlService, ClickEventBuffer, RedirectController
Dependents: AnalyticsService, ShortUrlRepository, UrlController, ClickBufferHealthIndicator
Call sites to update:
  service/UrlService.java:246  new UrlResponse(
  service/UrlService.java:116  new Prepared(
  service/UrlService.java:221  redirectCache.put(
Data flows:
  RedirectController → UrlService → ShortUrlRepository → [short_url]
  RedirectController → ClickEventBuffer → ShortUrlRepository → [short_url]
  RedirectController → ClickEventBuffer → ClickEventRepository → [click_event]
```

**Design (ADR-MC-1).** Impact analysis surfaced two facts that rule out the naive design:

1. The redirect cache holds `ShortUrl` objects whose `clickCount` is stale.
2. Click counts are persisted asynchronously in batches.

The options were:

* **A:** check the cached count. This never enforces the limit.
* **B:** an atomic conditional UPDATE per redirect. Exact, but it adds a write to the hot path.
* **C:** bypass the cache for limited links only, and accept an overshoot of up to one flush interval.

Option C was chosen. The overshoot is a documented trade-off, and B remains the upgrade path.

**Decomposition.** Tasks touching different files run in parallel:

| Wave | Tasks |
|---|---|
| 0 | `MC-T1` schema + entity ‖ `MC-T2` DTO contract |
| 1 | `MC-T3` service (depends on both) |

**Reliability path.** The scenario injects two faults into `impl:MC-T3`.

```
[060] CHAOS_INJECTED  impl:MC-T3  transient
[061] ATTEMPT_FAILED  impl:MC-T3  attempt 1 - TransientAgentException
[062] RETRY           impl:MC-T3  Retry 2/3 after 200 ms backoff
[063] CHAOS_INJECTED  impl:MC-T3  break-build        (a ';' is dropped in UrlService.java)
[090] AGENT_NOTE      validation  FAILED: java-syntax: UrlService.java:116: ';' expected
[095] REMEDIATION     validation  Cycle 1/2: re-running [impl:MC-T3, tests, docs, validation, …]
       COMPENSATED    impl:MC-T3  Reverted 7 file write(s) from previous execution
[155] STAGE_SUCCEEDED validation  validation-report@v2
```

Remediation is **targeted**. The workspace journal shows that only `impl:MC-T3` wrote `UrlService.java`, so `MC-T1` and `MC-T2` are not re-run, and the schema approval is not requested twice.

Measured: retries = 1, remediation cycles = 1, incidents recovered = 3, **MTTR ≈ 200 ms**, run COMPLETED.

---

## 3. Ambiguous: *"Make the URL shortener more secure and faster so it is ready for enterprise customers."*

**Understanding.** No intent was detected and three vague terms were found (`secure`, `faster`, `enterprise`), giving an ambiguity score of 1.0. The agent raised a **CLARIFICATION** checkpoint before any design work:

| Question | Options | Answer |
|---|---|---|
| Q-SEC: "more secure" against what? | a) X-Forwarded-For spoofing (rate-limit bypass) · b) SSRF / private destinations · c) API-key auth (needs product decision) | `a` |
| Q-PERF: "faster" for which path, what target? | a) negative cache for unknown codes · b) no change | `a; p99 redirect latency < 50ms under scanner traffic` |
| Q-SCOPE: what is "enterprise-ready"? | a) SSO / multi-tenancy · b) only the above · c) defer | `c` |

This was normalized into the intents `TRUSTED_PROXY` and `NEGATIVE_CACHE`, with the p99 target as an NFR. SSO and multi-tenancy were moved out of scope as a follow-up epic.

**Real bug fixed.** `ClientInfo.clientIp()` in the original service trusted `X-Forwarded-For` from anyone. An attacker could rotate the header to get a fresh rate-limit bucket on every request and to poison unique-visitor analytics. The fix:

* `app.trusted-proxies` (empty by default, so secure by default)
* use the right-most untrusted hop
* wire both callers to the fix

The generated test sends 4 POSTs with rotating spoofed IPs against a limit of 3 and expects `429`.

**Mid-flight amendment, then lineage-driven re-plan.**

```
[042] GRAPH_EXPANDED        planning  [impl:TP-T1, impl:TP-T2, impl:TP-T3, impl:NC-T1]
[043] REQUIREMENT_AMENDED   planning  "Security review addendum: also block … private network and cloud metadata addresses"
[045] STAGE_STARTED         requirements (execution #2)          clarification answers reused, not asked again
[047] DECISION              requirements  intents [SSRF_GUARD, TRUSTED_PROXY, NEGATIVE_CACHE]
[052] REPLAN  impact-analysis  input requirements changed v1 -> v2
[053] REPLAN  architecture     input requirements changed v1 -> v2
[054] REPLAN  planning         input requirements changed v1 -> v2
[079] GRAPH_EXPANDED        planning  [impl:SG-T1, …] (added [impl:SG-T1]); waves [[SG-T1, TP-T1, TP-T2, NC-T1], [TP-T3]]
```

`codebase-index@v1` was **not** re-run: it does not consume requirements. Four implementation tasks then ran in parallel (wave 0).

**Controlled autonomy.** These changes alter behaviour but involve no schema change and no new public endpoint, so impact analysis rates them MEDIUM. Under GUARDED autonomy the design review is therefore **auto-approved, and the reason is audited**: `AUTO_APPROVED architecture … risk MEDIUM is within autonomy level GUARDED`. The `application.yml` change still requires a human PROTECTED_CHANGE approval (`APR-2`), and the release still requires sign-off (`APR-3`). Running with `--autonomy SUPERVISED` sends the design review to a human as well.

---

## 4. Failure drills

### drill-rollback: code drift between analysis and implementation

After impact analysis, chaos simulates another developer renaming `expiresAt` in `UrlService.java`.

```
ATTEMPT_FAILED impl:MC-T3  ChangeConflictException: Anchor occurs 0 time(s)   (not retried: deterministic)
FALLBACK       impl:MC-T3  implementation-agent -> implementation-agent-fuzzy-anchor
ATTEMPT_FAILED impl:MC-T3  Cannot relocate anchor (0 whitespace-insensitive matches): a human must rebase
ROLLBACK       -           Restored 8 file(s) to baseline
RUN_FINISHED   -           status=FAILED_ROLLED_BACK
```

`INCIDENT.md` confirms the workspace has no differences from the original. `attempted-changes.diff` keeps the evidence, and the recommended action is to rebase and re-run.

### drill-safestop: agent emits a hard-coded credential

```
POLICY_EVALUATED impl:MC-T2  verdict SAFE_STOP  (SEC-002-hardcoded-secret Dtos.java)
POLICY_VIOLATION impl:MC-T2  CRITICAL guardrail breach, initiating safe-stop
SAFE_STOP        -           halting scheduling, draining in-flight agents
DRAINED          -           Interrupted in-flight stages [impl:MC-T1]
ROLLBACK         -           Restored … to baseline
```

The secret was **never written**, because policy runs before the write. The parallel stage `impl:MC-T1` was interrupted and drained **before** rollback. An earlier version rolled back first, and the in-flight stage then wrote after the rollback. This drill found that bug, and it is now fixed.

---

## Running your own requirement

```bash
# interactive: you answer clarifications and approvals in the terminal
java -jar sdlc-core/target/sdlc-core.jar run --scenario scenarios/ambiguous.json --interactive

# through the API (sdlc-api): approvals arrive as pending items you POST decisions to
curl -XPOST localhost:8090/api/v1/runs -H 'Content-Type: application/json' \
     -d '{"requirement":"Add a click limit (maxClicks) per link","type":"BROWNFIELD","approvals":"api"}'
```

Requirements outside the playbook's capabilities are recognised as such: no intent is found, so the `intents-identified` exit gate fails. With `ANTHROPIC_API_KEY` set, implementation tasks are drafted by the LLM and checked by the same gates.
