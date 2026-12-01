# Agentic SDLC on a Spring WebFlux service

An agentic software-engineering system that runs the full SDLC on a real codebase: requirements → codebase reasoning → design → task decomposition → implementation → tests → docs → validation → release readiness → final summary. It runs as a **governed, stateful, non-linear workflow**. Agents execute inside defined autonomy boundaries; humans own approvals and final quality.

The target codebase is `target-app/url-shortener`, a Spring Boot 3 WebFlux + R2DBC URL shortener with analytics, rate limiting and caching.

```
agentic-sdlc/
├── sdlc-core/                 orchestration engine, governance, agents, playbook, CLI   (JDK 17, zero deps)
├── sdlc-api/                  Spring Boot WebFlux control plane: runs, approvals, SSE audit stream
├── target-app/url-shortener/  the Spring WebFlux application the agents engineer on
├── scenarios/                 greenfield · brownfield · ambiguous · 2 failure drills
├── sample-runs/               evidence packs from real runs (summary, audit, lineage, diff, metrics)
├── docs/                      ARCHITECTURE.md · SCENARIOS.md · TESTING.md
├── openapi/                   OpenAPI 3 specs for both APIs (also served by Swagger UI in each app)
├── postman/                   collection for the control-plane API
└── run-demo.sh                one command: run every scenario + reliability report
```

## What it demonstrates (mapped to the brief)

| Requirement | Where |
|---|---|
| Requirement understanding / ambiguity | `RequirementsAgent`: vague-term detection, blocking CLARIFICATION checkpoint, normalized FR/NFR/AC; see the *ambiguous* scenario |
| Task decomposition | `PlanningAgent`: tasks with declared and file-conflict dependencies, parallel waves, AC coverage gate |
| Codebase reasoning (brownfield) | `CodebaseIndexAgent` + `ImpactAnalysisAgent`: roles, dependency graph, endpoints, tables, blast radius, call sites, data flows, edit feasibility |
| **Workflow orchestration** | `Orchestrator` + `SdlcPipeline`: explicit DAG with entry/exit gates; parallel branches and joins; dynamic graph expansion; lineage-driven re-plan; bounded retries; fallback agents; remediation back-edges; rollback; safe-stop; budgets; kill switch; checkpoint/resume |
| Governance | `PolicyEngine` (security, compliance, change control) on every write; autonomy levels; human checkpoints (clarification, design review, protected changes, release sign-off) |
| Audit-grade observability | Hash-chained `audit.jsonl` with `verify-audit`; `lineage.md`; `graph.mmd`; per-run `metrics.json`; cross-run `RELIABILITY.md` (success rate, retry/rollback frequency, MTTR, latency) |
| Engineering outputs | Production code, schema migrations, API changes, unit + integration tests, docs, CHANGELOG, release patch (`release/changes.patch`) |
| Final engineering summary | `SUMMARY.md` per run: plan/rationale, artifacts, risks/trade-offs/validation, human oversight, assumptions, limitations |

## Setup

Prerequisites: **JDK 17+**. Maven 3.9+ is only needed for the Spring modules and for `--build maven`.

### 1. Run everything (JDK only, ~10 seconds)

```bash
./run-demo.sh
```

This builds `sdlc-core` (with Maven if available, otherwise plain `javac`) and runs all five scenarios with scripted reviewers. It then prints the reliability report. Each run writes an evidence pack to `.sdlc/runs/<runId>/`.

### 2. Full validation of the generated code (recommended)

```bash
BUILD=maven ./run-demo.sh
```

In every run's sandbox, the validation stage now runs `mvn -B test` on the modified URL shortener. That compiles it and executes the existing tests plus the generated ones.

### 3. Be the human in the loop

```bash
mvn -q -DskipTests package        # or rely on run-demo.sh having built sdlc-core
java -jar sdlc-core/target/sdlc-core.jar run --scenario scenarios/ambiguous.json --interactive
```

You will answer the clarification questions, approve or reject the schema/config changes and sign off the release in the terminal.

### 4. Control plane API (Spring WebFlux) + Postman

```bash
mvn -q -DskipTests package
java -jar sdlc-api/target/sdlc-api.jar          # from the repository root, port 8090
```

Import `postman/Agentic-SDLC.postman_collection.json`. The flow is:

1. Start a run.
2. Watch `/events` (Server-Sent Events).
3. GET pending approvals.
4. POST decisions.
5. Read `/summary`, `/diff` and `/graph`.
6. Verify the audit chain.

### Swagger UI (interactive API docs)

| App | Swagger UI | Spec |
|---|---|---|
| URL shortener (port 8080) | http://localhost:8080/swagger-ui.html | `/openapi.yaml` (curated, with examples) · `/v3/api-docs` (generated) |
| Agent control plane (port 8090) | http://localhost:8090/swagger-ui.html | `/openapi.yaml` · `/v3/api-docs` |

Use the dropdown at the top right to switch between the curated spec and the one generated from code. In each operation, pick an example from the **Examples** dropdown, then click **Try it out** and **Execute**. The same specs are in `openapi/`; import them into Postman or https://editor.swagger.io without running anything.

### Other CLI commands

```bash
java -jar sdlc-core/target/sdlc-core.jar run --scenario scenarios/greenfield.json --halt-after planning   # pause
java -jar sdlc-core/target/sdlc-core.jar resume .sdlc/runs/<runId>                                       # resume
java -jar sdlc-core/target/sdlc-core.jar verify-audit .sdlc/runs/<runId>                                 # tamper check
java -jar sdlc-core/target/sdlc-core.jar report                                                          # reliability
# options: --autonomy SUPERVISED|GUARDED|AUTONOMOUS   --build parse|maven|auto   --chaos transient:impl,break-build:impl:MC-T3
```

Optional LLM: `export ANTHROPIC_API_KEY=…` (and `SDLC_LLM_MODEL`). Implementation tasks are then drafted by the LLM and pass through the same policy, approval and validation gates, with the deterministic playbook as fallback.

### Applying a release to the target app

```bash
cd target-app/url-shortener
git apply ../../.sdlc/runs/<runId>/release/changes.patch      # or copy from .sdlc/runs/<runId>/workspace/
mvn clean package && java -jar target/url-shortener.jar
```

## Documentation

* [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md): components, orchestration model, control flow, governance, key decisions
* [`docs/SCENARIOS.md`](docs/SCENARIOS.md): greenfield, brownfield, ambiguous and drills, each with decomposition, orchestration and validation evidence
* [`docs/TESTING.md`](docs/TESTING.md): testing approach, what was and was not verified, limitations, trade-offs
* `sample-runs/*/SUMMARY.md`: the final engineering summary of each run
