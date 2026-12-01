# Architecture overview

The system has three parts:

* **`sdlc-core`**: the agentic SDLC engine. It is pure Java 17 with zero runtime dependencies and contains the orchestrator, governance, agents and playbook.
* **`sdlc-api`**: a Spring Boot WebFlux control plane where humans start runs, answer approvals, stream the audit trail and inspect evidence.
* **`target-app/url-shortener`**: the Spring Boot WebFlux service the agents engineer on. It is a separate repository and is never modified in place.

```mermaid
flowchart LR
  subgraph Humans
    PO[Product owner / reviewer / release manager]
  end
  subgraph API["sdlc-api (WebFlux)"]
    RC[RunController] --> RR[RunRegistry]
    RR --> AG[ApiApprovalGateway]
  end
  subgraph CORE["sdlc-core"]
    O[Orchestrator<br/>DAG scheduler] --> G[WorkflowGraph<br/>stages + gates]
    O --> CTX[RunContext<br/>ArtifactStore + decisions]
    O --> AGT[Agents]
    AGT --> PB[Playbook / LLM]
    AGT -->|guarded writes| WS[Workspace sandbox<br/>journaled, rollback]
    AGT -->|every write| PE[PolicyEngine]
    O --> AU[AuditLog<br/>hash-chained]
    O --> M[MetricsCollector]
    O --> CP[Checkpoints<br/>state.json]
  end
  PO -- REST / SSE --> RC
  PO -- console --> CLI[CLI Main]
  CLI --> O
  RR --> O
  WS -. copy .- TA[(target-app/url-shortener)]
  WS -->|release/changes.patch| PO
```

## 1. Orchestration model

### Explicit dependency graph (not a chain)

`SdlcPipeline` declares the workflow as a DAG of `StageSpec`s. Each stage declares:

| Attribute | Purpose |
|---|---|
| `dependsOn` | Edges. A stage with several dependencies is a **synchronisation barrier** (join). |
| `inputs` | Artifact keys it reads. Every read is recorded, which gives lineage. |
| `entry` / `exit` gates | Conditions evaluated **by the orchestrator**, never self-reported by the agent. |
| `retry` | Bounded attempts with exponential backoff, for transient failures only. |
| `fallback` | Alternative agent used when the primary fails permanently. |
| `remediation` | Bounded **back-edge**: when this stage fails, re-run the targets (e.g. `impl:*`) with the findings as feedback. |
| `review` | Dynamic risk function, used to decide whether a human must review the output. |

```mermaid
flowchart TD
  R[requirements] --> I[impact-analysis]
  C[codebase-index] --> I
  I --> A[architecture<br/>review gate]
  A --> P[planning]
  P --> T1[impl:T1] & T2[impl:T2]
  T1 & T2 --> T3[impl:T3]
  T3 --> TS[tests] & D[docs]
  TS --> V[validation]
  D --> V
  V -. remediate .-> T3
  V --> RL[release-readiness<br/>sign-off]
  RL --> S[summary]
```

* **Parallel paths:**
  * `requirements` ‖ `codebase-index`
  * implementation tasks in the same wave (e.g. `MC-T1` ‖ `MC-T2`)
  * `tests` ‖ `docs`
* **Synchronisation:** `impact-analysis`, `tests`, `docs` and `validation` are joins. A stage only starts when **all its ancestors** have succeeded, not just its direct parents. Invalidating an upstream stage therefore blocks everything below it until the lineage is re-evaluated.
* **Dynamic expansion:** after `planning` succeeds, a hook reads the plan and adds one `impl:<task>` node per task, with the task's dependencies. It then re-wires the `tests`/`docs` joins. If the plan changes later, tasks no longer present are **superseded**: their writes are reverted and the node is removed.

### Stateful, non-linear execution

The scheduler loop is in `Orchestrator.run`:

1. Check the governance budgets: kill-switch file, wall-clock budget, execution budget.
2. Submit every ready stage to a worker pool (parallelism 4).
3. Wait for any completion, then **re-evaluate**:
   * a stale-input guard;
   * lineage invalidation;
   * success hooks (dynamic expansion);
   * scenario events (requirement amendments);
   * remediation back-edges;
   * failure → rollback / safe-stop.
4. Write a checkpoint to `state.json` (atomically) after every transition.

Non-linear behaviours you can see in the audit trail:

| Behaviour | Trigger | Mechanism |
|---|---|---|
| Review loop | Human rejects a design | Stage re-runs with `Reviewer feedback: …` as input; bounded by `maxReviewCycles` |
| Remediation | Validation fails | Back-edge to the `impl:*` stages **that wrote the failing files** (found via the workspace journal), then downstream |
| Re-plan on upstream change | Requirement amended mid-flight | Requirements v2 → lineage invalidates **only consumers of the old version**; independent branches are kept |
| Graph re-expansion | Plan v2 adds/removes tasks | New `impl:` nodes added, obsolete ones superseded and reverted |
| Pause / resume | `STOP` file, API `pause`, `--halt-after` | Drain in-flight work, checkpoint, `resume <runDir>` continues the same audit chain |

### Cross-stage context and decision lineage

* **`ArtifactStore`**: a versioned blackboard. Each `Artifact` records `producedBy`, a content hash and `derivedFrom` (the exact `key@vN` versions consumed). Identical content does not create a new version, so it does not trigger a spurious re-plan.
* **Decisions** (`DEC-n`): every design choice (ADR), approval, clarification, assumption, amendment, re-plan and rollback is recorded with its actor and inputs.
* `lineage.md` renders both, plus the per-stage consumed versions.

## 2. Governance and controlled autonomy

### Human checkpoints

All human interaction goes through `RunContext.requestApproval`, which applies the **autonomy policy** first:

| Kind | SUPERVISED (L0) | GUARDED (L1, default) | AUTONOMOUS (L2) |
|---|---|---|---|
| CLARIFICATION (blocking ambiguity) | human | human | human |
| OUTPUT_REVIEW (e.g. design) | human | human if risk ≥ HIGH, else auto-approved (audited) | auto |
| PROTECTED_CHANGE (schema / build / config) | human | human | auto |
| RELEASE_SIGNOFF | human | human | human |
| anything with CRITICAL risk | human | human | human |

Auto-approvals are written to the audit trail with the reason (`risk MEDIUM within autonomy GUARDED`), so autonomy is always traceable. Gateways:

* `ConsoleApprovalGateway`: the CLI with `--interactive`.
* `ApiApprovalGateway`: REST. It times out to a **safe default**: approvals are rejected, and clarifications fall back to recorded assumptions.
* `ScriptedApprovalGateway`: for reproducible demos. These decisions are labelled `SCRIPTED` in the audit trail.

### Policy guardrails (`PolicyEngine`)

Policy is evaluated on **every change set before it touches the workspace**, and again on all added lines during validation.

| Rule | Category | Action |
|---|---|---|
| SEC-001 path outside repo scope / traversal | security | SAFE_STOP |
| SEC-002 hard-coded secret (keys, tokens, private keys) | security | SAFE_STOP |
| SEC-003 dangerous APIs (exec, trust-all TLS, Java deserialization) | security | BLOCK |
| CMP-001 logging client IP / personal data | compliance | BLOCK |
| CMP-002 disabling tests | compliance | BLOCK |
| CHG-001 protected paths (schema.sql, pom.xml, application*.yml, Dockerfile, CI) | change control | REQUIRE_APPROVAL |
| CHG-002 file deletion | change control | REQUIRE_APPROVAL |
| CHG-003 destructive SQL (DROP/TRUNCATE) | change control | REQUIRE_APPROVAL (CRITICAL) |
| CHG-004 oversized change set | change control | REQUIRE_APPROVAL |

### Reliability controls

| Control | Implementation |
|---|---|
| Bounded retries | `RetryPolicy(maxAttempts, backoff)`. Only `TransientAgentException` / gate failures are retried; deterministic failures go straight to the fallback |
| Fallback | Per stage. Implementation: deterministic playbook → whitespace-tolerant anchor relocation (or LLM → playbook) |
| Compensation | Every workspace write is journaled per stage. A stage's own writes are undone before it re-executes (idempotency) or after a failed attempt |
| Rollback | On run failure or rejection: in-flight agents are **interrupted and drained first**, then the workspace is restored to baseline. The attempted diff is kept as evidence (`attempted-changes.diff`, `INCIDENT.md`) |
| Safe-stop | CRITICAL policy breach, execution budget (runaway loops) or wall-clock budget → halt scheduling, drain, roll back, preserve evidence |
| Isolation | Agents only write to `runs/<id>/workspace`, and path-escape attempts throw. The original repo changes only when a human applies `release/changes.patch` |
| Drift safety | Edits are **anchored** (exact text that must occur once). Impact analysis dry-runs every edit first (shift-left), and a drifted anchor fails loudly rather than corrupting a file |

## 3. Observability

* **`audit.jsonl`** is append-only JSON Lines. Each event carries `prevHash`, and `hash = sha256(prevHash + event)`. `verify-audit` recomputes the chain and reports the first modified, removed or re-ordered event. The chain continues across resume.
* **Metrics** are collected per run in `metrics.json` and aggregated across runs (`report` → `RELIABILITY.md`, or `GET /api/v1/reliability`):
  * stage success rate
  * retries and retry rate
  * fallbacks
  * remediation cycles
  * re-plans
  * rollbacks
  * approvals (requested / rejected, human wait time)
  * policy violations
  * **MTTR**: from failure detection to recovery of that stage or remediation scope
  * end-to-end latency, split into agent latency and human wait, with p50/p95 per stage
* **Evidence pack per run:** `SUMMARY.md` (or `INCIDENT.md`), `lineage.md`, `graph.mmd` (stage statuses as a Mermaid graph), `changes.diff`, `release/changes.patch`, `artifacts/*.json|md`, `state.json`.

## 4. Agents

| Agent | SDLC phase | Notes |
|---|---|---|
| `RequirementsAgent` | Requirement understanding | Intent detection, vague-term catalogue → clarification checkpoint, normalization into FR/NFR/AC/assumptions/out-of-scope. Answers are reused when it re-runs. |
| `CodebaseIndexAgent` | Codebase reasoning | Types and roles, dependency graph, endpoints, repository → entity → table, schema, config keys |
| `ImpactAnalysisAgent` | Codebase reasoning | Impacted classes, blast radius (reverse dependencies), every call site of changed contracts, data flows (controller → … → table), dry-run feasibility of every edit, expected policy outcome |
| `ArchitectureAgent` | Design | Components, API/schema changes, ADRs with alternatives, risk register. Turns reviewer feedback into design parameters plus a new ADR. |
| `PlanningAgent` | Task decomposition | Tasks with declared and **file-conflict** dependencies, parallel waves, AC coverage check |
| `ImplementationAgents` | Implementation | Deterministic (playbook), WhitespaceTolerant (fallback), LlmBacked (Anthropic, when `ANTHROPIC_API_KEY` is set) |
| `TestAgent` | Testing | Generates unit/integration tests and an AC → test traceability matrix (`// Verifies XX-ACn`) |
| `DocumentationAgent` | Documentation | Feature docs, README sections, CHANGELOG, per-run change note |
| `ValidationAgent` | Validation | Syntax (javac front-end), Maven build and tests, policy re-scan, traceability, plan completion, hygiene. **Independent of the implementers.** |
| `ReleaseReadiness` | Release | Computed checklist (incl. audit-chain verification), version bump, rollback plan, patch. Always followed by human sign-off. |
| `Summary` | Final summary | Plan/rationale, artifacts, risks/trade-offs/validation, human oversight, assumptions, limitations, metrics |

**Deterministic playbook vs LLM.** The playbook (`playbook/*Recipe`) holds engineering knowledge for this codebase: normalized requirements, ADRs, risks and anchored code changes. It makes the prototype run offline and reproducibly, which is what an evaluation needs. The LLM plugs in at the agent boundary behind `LlmClient`, and its output is **untrusted**. It passes the same exit gates, policy engine, human checkpoints and validation as the playbook. If it fails, the orchestrator falls back to the playbook.

## 5. Key decisions

| Decision | Alternatives | Why |
|---|---|---|
| Zero-dependency core | Spring/LangChain4j in the core | The engine must be auditable, testable in isolation and runnable with only a JDK. Spring lives at the edge (`sdlc-api`). |
| DAG + bounded back-edges | Free-form agent loops; a pure DAG | Keeps the graph analyzable (topological order, cycle detection) while still allowing governed non-linear loops. Budgets stop runaway loops. |
| Orchestrator owns gates, retries and approvals | Agents self-assess | Agents do not grade their own work. Control flow is policy, not agent opinion. |
| Anchored edits | Whole-file rewrites; line-number patches | Reviewable, drift-safe and composable across tasks. They fail loudly instead of corrupting a file. |
| Sandbox + patch promotion | Agents commit to the repo | The original is untouched until a human applies the patch, which makes rollback trivially safe. |
| Hash-chained JSONL audit | A database | Tamper-evident, append-only, greppable and portable as evidence. |
| Lineage-driven invalidation | Re-run everything downstream | Re-plans only what an upstream change actually affects (the ambiguous scenario keeps `codebase-index@v1`). |
