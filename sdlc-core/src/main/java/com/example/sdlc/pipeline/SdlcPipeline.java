package com.example.sdlc.pipeline;

import com.example.sdlc.agents.Agent;
import com.example.sdlc.agents.ArchitectureAgent;
import com.example.sdlc.agents.CodebaseIndexAgent;
import com.example.sdlc.agents.DocumentationAgent;
import com.example.sdlc.agents.ImpactAnalysisAgent;
import com.example.sdlc.agents.ImplementationAgents;
import com.example.sdlc.agents.PlanningAgent;
import com.example.sdlc.agents.ReleaseAndSummaryAgents;
import com.example.sdlc.agents.RequirementsAgent;
import com.example.sdlc.agents.TestAgent;
import com.example.sdlc.agents.ValidationAgent;
import com.example.sdlc.engine.Gate;
import com.example.sdlc.engine.RunContext;
import com.example.sdlc.engine.StageSpec;
import com.example.sdlc.engine.StageSpec.RemediationPolicy;
import com.example.sdlc.engine.StageSpec.RetryPolicy;
import com.example.sdlc.engine.WorkflowGraph;
import com.example.sdlc.governance.Approvals;
import com.example.sdlc.llm.LlmClient;
import com.example.sdlc.model.Enums.RiskLevel;
import com.example.sdlc.model.Enums.StageStatus;
import com.example.sdlc.util.Json;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The SDLC workflow definition: stages, dependencies (parallel branches + joins), entry/exit gates,
 * retry / fallback / remediation policies and review checkpoints. Implementation nodes are added
 * dynamically from the plan.
 *
 * <pre>
 *   requirements ─┐                     ┌─ impl:T1 ─┐            ┌─ tests ─┐
 *                 ├─ impact ─ architecture ─ planning ┤  (waves)  ├────────┤          ├─ validation ─ release ─ summary
 *   codebase-index┘    (join)   [review]          └─ impl:Tn ─┘            └─ docs ──┘    ↺ remediate impl:*
 * </pre>
 */
public final class SdlcPipeline {

    private SdlcPipeline() {
    }

    public static WorkflowGraph build() {
        WorkflowGraph g = new WorkflowGraph();

        g.add(StageSpec.stage("requirements", "REQUIREMENTS", new RequirementsAgent())
                .exit(gate("intents-identified", c -> !Json.list(data(c, "requirements").get("intents")).isEmpty(),
                        "At least one actionable intent"))
                .exit(gate("acceptance-criteria-defined", c -> !Json.list(data(c, "requirements").get("acceptanceCriteria")).isEmpty(),
                        "Acceptance criteria present"))
                .exit(gate("ambiguity-resolved", c -> Boolean.TRUE.equals(Json.map(data(c, "requirements").get("ambiguity")).get("resolved")),
                        "No open clarification questions")));

        g.add(StageSpec.stage("codebase-index", "CODEBASE_REASONING", new CodebaseIndexAgent())
                .exit(gate("index-non-empty", c -> !Json.list(data(c, "codebase-index").get("classes")).isEmpty(),
                        "Target code indexed")));

        g.add(StageSpec.stage("impact-analysis", "CODEBASE_REASONING", new ImpactAnalysisAgent())
                .dependsOn("requirements", "codebase-index")
                .inputs("requirements", "codebase-index")
                .entry(artifacts("requirements", "codebase-index"))
                .exit(gate("edits-feasible", c -> Boolean.TRUE.equals(data(c, "impact").get("feasible")),
                        "Every planned edit applies cleanly to the current code"))
                .retry(RetryPolicy.of(1)));

        g.add(StageSpec.stage("architecture", "DESIGN", new ArchitectureAgent())
                .dependsOn("impact-analysis")
                .inputs("requirements", "impact")
                .entry(artifacts("requirements", "impact"))
                .exit(gate("adr-per-intent", c -> {
                    Map<String, Object> d = data(c, "design");
                    Set<String> withAdr = new LinkedHashSet<>();
                    for (Object a : Json.list(d.get("adrs"))) withAdr.add(Json.str(Json.map(a).get("intent")));
                    return withAdr.containsAll(Json.strings(d.get("intents")));
                }, "Every intent has at least one ADR"))
                .exit(gate("risks-registered", c -> !Json.list(data(c, "design").get("risks")).isEmpty(), "Risk register present"))
                .review(Approvals.Kind.OUTPUT_REVIEW, c -> RiskLevel.valueOf(Json.str(data(c, "design").get("riskLevel")))));

        g.add(StageSpec.stage("planning", "TASK_DECOMPOSITION", new PlanningAgent())
                .dependsOn("architecture")
                .inputs("requirements", "design")
                .exit(gate("acceptance-covered", c -> Json.list(data(c, "plan").get("uncoveredAcceptance")).isEmpty(),
                        "Every acceptance criterion maps to a task"))
                .exit(gate("plan-acyclic", SdlcPipeline::planAcyclic, "Task graph is a DAG")));

        g.add(StageSpec.stage("tests", "TESTING", new TestAgent())
                .dependsOn("planning")
                .inputs("plan", "requirements")
                .exit(gate("acceptance-traced", c -> Json.list(data(c, "test-matrix").get("uncovered")).isEmpty(),
                        "Every acceptance criterion has a test")));

        g.add(StageSpec.stage("docs", "DOCUMENTATION", new DocumentationAgent())
                .dependsOn("planning")
                .inputs("plan", "design", "requirements"));

        g.add(StageSpec.stage("validation", "VALIDATION", new ValidationAgent())
                .dependsOn("tests", "docs")
                .inputs("plan", "test-matrix", "docs")
                .entry(gate("changes-present", c -> !c.workspace().changedFiles().isEmpty(), "Workspace contains changes"))
                .exit(gate("validation-passed", c -> Boolean.TRUE.equals(data(c, "validation-report").get("passed")),
                        "All validation checks green"))
                .retry(RetryPolicy.of(1))
                .remediation(new RemediationPolicy(List.of("impl:"), 2)));

        g.add(StageSpec.stage("release-readiness", "RELEASE", new ReleaseAndSummaryAgents.ReleaseReadiness())
                .dependsOn("validation")
                .inputs("validation-report", "design", "impact", "plan", "test-matrix")
                .entry(gate("validation-passed", c -> Boolean.TRUE.equals(data(c, "validation-report").get("passed")),
                        "Validation report is green"))
                .review(Approvals.Kind.RELEASE_SIGNOFF, c -> RiskLevel.valueOf(Json.str(data(c, "impact").get("riskLevel")))));

        g.add(StageSpec.stage("summary", "SUMMARY", new ReleaseAndSummaryAgents.Summary())
                .dependsOn("release-readiness"));
        return g;
    }

    /** Success hook: after planning, (re)expand the graph with one node per implementation task. */
    public static void expand(String stageId, RunContext ctx) {
        if (stageId.equals("planning")) expandFromPlan(ctx);
    }

    public static void expandFromPlan(RunContext ctx) {
        if (!ctx.artifacts().has("plan")) return;
        WorkflowGraph g = ctx.graph();
        Map<String, Object> plan = ctx.artifacts().data("plan");
        List<Object> tasks = Json.list(plan.get("tasks"));
        Set<String> wanted = new LinkedHashSet<>();
        for (Object t : tasks) wanted.add("impl:" + Json.str(Json.map(t).get("id")));

        for (StageSpec s : g.all()) {
            if (s.id().startsWith("impl:") && !wanted.contains(s.id())) {
                int undone = ctx.workspace().undoStage(s.id());
                g.remove(s.id());
                ctx.setStageStatus(s.id(), StageStatus.SUPERSEDED);
                ctx.audit().record("STAGE_SUPERSEDED", s.id(), "orchestrator",
                        "Task no longer in plan; reverted " + undone + " write(s)");
            }
        }
        LlmClient llm = ctx.llm();
        Agent primary = llm.available() ? new ImplementationAgents.LlmBacked() : new ImplementationAgents.Deterministic();
        Agent fallback = llm.available() ? new ImplementationAgents.Deterministic() : new ImplementationAgents.WhitespaceTolerant();
        List<String> added = new ArrayList<>();
        for (Object o : tasks) {
            Map<String, Object> t = Json.map(o);
            String id = "impl:" + Json.str(t.get("id"));
            List<String> deps = new ArrayList<>(List.of("planning"));
            for (String d : Json.strings(t.get("dependsOn"))) deps.add("impl:" + d);
            if (g.get(id) == null) {
                g.add(StageSpec.stage(id, "IMPLEMENTATION", primary)
                        .fallback(fallback)
                        .inputs("plan", "design")
                        .entry(artifacts("plan", "design"))
                        .retry(RetryPolicy.of(3))
                        .dynamic());
                added.add(id);
            }
            g.setDependencies(id, deps);
        }
        for (String join : List.of("tests", "docs")) {
            List<String> deps = new ArrayList<>(List.of("planning"));
            deps.addAll(wanted);
            g.setDependencies(join, deps);
        }
        g.topologicalOrder();
        ctx.audit().record("GRAPH_EXPANDED", "planning", "orchestrator",
                "Implementation nodes " + wanted + (added.isEmpty() ? "" : " (added " + added + ")")
                        + "; waves " + plan.get("parallelWaves") + "; agents " + primary.name() + " / fallback " + fallback.name());
    }

    // ------------------------------------------------------------------ gate helpers

    private static Map<String, Object> data(RunContext c, String key) {
        return c.artifacts().data(key);
    }

    private static Gate gate(String name, java.util.function.Predicate<RunContext> p, String description) {
        return new Gate(name, c -> p.test(c) ? Gate.Result.pass(description) : Gate.Result.fail(description + ": NOT met"));
    }

    private static Gate artifacts(String... keys) {
        return new Gate("inputs-available", c -> {
            List<String> missing = new ArrayList<>();
            for (String k : keys) if (!c.artifacts().has(k)) missing.add(k);
            return missing.isEmpty() ? Gate.Result.pass("inputs " + List.of(keys)) : Gate.Result.fail("missing " + missing);
        });
    }

    private static boolean planAcyclic(RunContext c) {
        WorkflowGraph tmp = new WorkflowGraph();
        List<Object> tasks = Json.list(data(c, "plan").get("tasks"));
        for (Object o : tasks) tmp.add(StageSpec.stage(Json.str(Json.map(o).get("id")), "TASK", null));
        for (Object o : tasks) {
            Map<String, Object> t = Json.map(o);
            for (String d : Json.strings(t.get("dependsOn"))) tmp.addDependency(Json.str(t.get("id")), d);
        }
        try {
            tmp.topologicalOrder();
            return true;
        } catch (IllegalStateException e) {
            return false;
        }
    }
}
