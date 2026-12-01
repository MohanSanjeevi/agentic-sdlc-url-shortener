# Testing approach, limitations and trade-offs

## Testing approach

| Layer | What | Where |
|---|---|---|
| Engine semantics | Parallel branches and joins, bounded retry, fallback without retry for permanent errors, rollback on failure, bounded remediation back-edge (1 + 2 cycles), recovery after remediation, safe-stop (downstream never runs, workspace clean, audit intact), lineage invalidation re-runs **only** consumers, cycle rejection, execution budget stops runaway loops | `sdlc-core/src/test/.../engine/OrchestratorTest.java` |
| Guardrails | Secrets and path traversal cause safe-stop; schema/config changes need approval; DROP is CRITICAL; disabling tests or logging IPs is blocked; clean code is allowed; autonomy matrix; **audit tamper detection** (editing one event is detected at that seq); anchored edits, ambiguous/missing anchors, path escape, undo and rollback | `.../governance/GovernanceTest.java` |
| End-to-end | All 5 scenarios against the real target app with expected statuses, metrics and invariants (design v2 with SSRF guard; retry = 1 and remediation = 1; intents after amendment; `codebase-index` stays v1; `impl:SG-T1` added; drills leave a clean workspace and an `INCIDENT.md`); pause → resume completes with an intact chain | `.../ScenarioEndToEndTest.java` |
| Generated code | Every run parses all Java files with the JDK compiler front-end. `--build maven` additionally compiles the target app and runs its full test suite (existing tests plus the generated ones) inside the sandbox | `ValidationAgent` |
| Generated tests | Unit and integration tests per acceptance criterion, traced through `// Verifies XX-ACn` and enforced by the `acceptance-traced` gate | `TestAgent`, `artifacts/test-matrix.md` |

Run:

```bash
mvn -pl sdlc-core test                 # 25 tests, ~5 s
./run-demo.sh                          # all scenarios + reliability report (JDK only)
BUILD=maven ./run-demo.sh              # + compile and test the generated code in each sandbox
```

### What was verified while building this

* All of `sdlc-core` was compiled and **all 25 tests were executed and pass** with JDK 21 (release 17 target).
* All 5 scenarios were run end-to-end many times. Three concurrency bugs were found and fixed this way:
  1. A workspace read raced with a parallel revert.
  2. Rollback ran before in-flight agents had drained.
  3. Remediation re-ran tasks that did not need it, which triggered a redundant approval.
* The audit chain was verified on every run and across pause/resume.

**Not verified in the authoring environment** (no Maven Central access there). Run these on your machine:

* `mvn test` of the **target app** with the generated changes, i.e. `--build maven`. The generated code passes the syntax gate and was reviewed against the Spring Boot 3.3 / Reactor APIs, but it has not been compiled against Spring here.
* Compilation of `sdlc-api` (Spring WebFlux control plane). It is thin and uses only standard Spring/Reactor APIs.
* The live Anthropic LLM path (`ANTHROPIC_API_KEY`). The client and the fallback path are implemented; the fallback is exercised.

## Limitations

1. **Deterministic synthesis is playbook-bound.** Offline, the agents can only implement intents that exist in `playbook/` (5 capabilities for this codebase). Requirement understanding, ambiguity detection, codebase indexing, impact analysis, planning, orchestration, governance and validation are general. Code synthesis outside the playbook needs the LLM path.
2. **Intent and ambiguity detection is keyword-based** in offline mode. It is transparent and testable, but it will miss paraphrases. The LLM path is the natural upgrade, with output validated by the same exit gates.
3. **Codebase analysis is regex-based**, not a full AST/type resolution (e.g. JavaParser). It is good for roles, dependencies, endpoints and call sites in a conventional Spring codebase. It can mis-attribute in unusual code (nested types, generics-heavy APIs).
4. **Syntax gate ≠ compile gate.** Without `--build maven`, type errors (as opposed to syntax errors) are not caught. The summary states this explicitly for every run that skipped Maven.
5. **Resume after a hard crash** (kill -9 in the middle of a write) re-executes interrupted stages. The undo journal is in memory, so rollback falls back to restoring from the original repository. Pause/resume via the kill switch is fully supported.
6. **Single process.** Runs, approvals and checkpoints are local files. Multi-instance operation would need a shared store for the checkpoint and the approval queue (e.g. Postgres) and a distributed lock per run.
7. **The secret scanner uses patterns**, not entropy analysis or a vendor scanner (gitleaks/trufflehog). Treat it as a guardrail, not a guarantee.
8. **The p99 latency NFR** from the ambiguous scenario is recorded and carried to release notes, but not measured. A load test is a post-deploy activity.

## Trade-offs

| Choice | Benefit | Cost |
|---|---|---|
| Playbook-first, LLM optional | Reproducible, offline, auditable evaluation; zero token cost; the same gates apply to both | Less general in offline mode |
| Anchored edits | Drift-safe, reviewable, composable, fail loudly | Recipes must be written against exact text; formatting changes trigger the fallback |
| Orchestrator-owned gates | Agents cannot self-certify | More stage definitions to maintain |
| Strict policy (safe-stop on secrets) | No secret ever reaches disk | Possible false positives stop a run (safe failure mode) |
| Scripted approvals for demos | Deterministic evidence | Must never be used in production: every decision is labelled `SCRIPTED` and the API defaults to real approvals |
| Approval timeout → reject | Safe default when no human is around | A forgotten approval stops the run (visible as `API_TIMEOUT` in the audit) |
| GUARDED autonomy default | Humans see every schema/config change and every HIGH-risk design | Slower than full autonomy; switch with `--autonomy` |
| Zero-dependency core with a hand-written JSON codec | Runs anywhere with a JDK; tiny attack surface | Hand-written JSON codec (fully tested round-trip, but not Jackson) |
