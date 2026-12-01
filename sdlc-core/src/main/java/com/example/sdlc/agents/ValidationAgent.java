package com.example.sdlc.agents;

import com.example.sdlc.engine.AgentContext;
import com.example.sdlc.governance.PolicyEngine;
import com.example.sdlc.util.Json;
import com.example.sdlc.workspace.BuildRunner;
import com.example.sdlc.workspace.FileChange;
import com.example.sdlc.workspace.Workspace;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Independent verification of the change set (agents do not grade their own work):
 * build/syntax, tests (Maven), policy re-scan of every added line, acceptance traceability,
 * plan completion and hygiene. Produces a report; the orchestrator's exit gate decides.
 */
public final class ValidationAgent implements Agent {

    @Override
    public String name() {
        return "validation-agent";
    }

    @Override
    public Output run(AgentContext ctx) throws Exception {
        Map<String, Object> plan = ctx.input("plan");
        Map<String, Object> matrix = ctx.input("test-matrix");
        ctx.input("docs");
        Workspace ws = ctx.workspace();
        List<Object> checks = new ArrayList<>();
        List<String> blocking = new ArrayList<>();

        // 1. syntax (always) and build/tests (Maven) depending on mode
        BuildRunner.Result syntax = BuildRunner.syntaxCheck(ws);
        check(checks, blocking, "java-syntax", syntax.passed(), syntax.passed() ? syntax.outputTail() : String.join("\n", syntax.errors()));
        BuildRunner.Mode mode = ctx.run().options().buildMode();
        boolean runMaven = mode == BuildRunner.Mode.MAVEN || (mode == BuildRunner.Mode.AUTO && BuildRunner.mavenAvailable());
        if (syntax.passed() && runMaven) {
            BuildRunner.Result mvn = BuildRunner.mavenTest(ws, 15);
            check(checks, blocking, "maven-build-and-tests", mvn.passed(), mvn.passed() ? "mvn -B test: BUILD SUCCESS" : String.join("\n", mvn.errors()));
        } else if (!runMaven) {
            checks.add(Map.of("name", "maven-build-and-tests", "passed", true, "skipped", true,
                    "details", "Skipped (build mode " + mode + "): run with --build maven to compile and execute the test suite"));
        }

        // 2. policy re-scan of the full diff (added lines only)
        StringBuilder plus = new StringBuilder();
        for (String line : ws.diffAgainstOriginal().split("\n")) {
            if (line.startsWith("+") && !line.startsWith("+++")) plus.append(line.substring(1)).append('\n');
        }
        PolicyEngine.Verdict v = ctx.run().policy().evaluate(List.of(FileChange.append("src/added-lines", plus.toString())));
        List<String> hard = v.findings().stream()
                .filter(f -> f.action() == PolicyEngine.Action.BLOCK || f.action() == PolicyEngine.Action.SAFE_STOP)
                .map(f -> f.rule() + ": " + f.message()).toList();
        check(checks, blocking, "policy-rescan", hard.isEmpty(), hard.isEmpty() ? "No blocking findings in added lines" : String.join("; ", hard));

        // 3. acceptance traceability
        List<String> uncovered = Json.strings(matrix.get("uncovered"));
        check(checks, blocking, "acceptance-traceability", uncovered.isEmpty(),
                uncovered.isEmpty() ? "Every acceptance criterion has at least one test" : "Uncovered: " + uncovered);

        // 4. plan completion: every task's files exist and every task produced a change record
        List<String> missing = new ArrayList<>();
        for (Object o : Json.list(plan.get("tasks"))) {
            Map<String, Object> t = Json.map(o);
            if (!ctx.run().artifacts().has("changes:" + t.get("id"))) missing.add(t.get("id") + " (no change record)");
            for (String f : Json.strings(t.get("files"))) if (!ws.exists(f)) missing.add(f);
        }
        check(checks, blocking, "plan-completion", missing.isEmpty(), missing.isEmpty() ? "All planned tasks applied" : "Missing: " + missing);

        // 5. hygiene
        List<String> dirty = new ArrayList<>();
        for (String f : ws.changedFiles()) {
            if (!ws.exists(f)) continue;
            String c = ws.read(f);
            if (c.contains("<<<<<<<") || c.contains(">>>>>>>") || c.contains("TODO(agent)")) dirty.add(f);
        }
        check(checks, blocking, "hygiene", dirty.isEmpty(), dirty.isEmpty() ? "No conflict markers / agent TODOs" : "Found in " + dirty);

        boolean passed = blocking.isEmpty();
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("passed", passed);
        report.put("buildMode", mode.name());
        report.put("checks", checks);
        report.put("changedFiles", ws.changedFiles());
        report.put("blockingSummary", String.join(" | ", blocking));
        StringBuilder md = new StringBuilder("# Validation report: ").append(passed ? "PASSED" : "FAILED").append("\n\n| Check | Result | Details |\n|---|---|---|\n");
        for (Object o : checks) {
            Map<String, Object> c = Json.map(o);
            String res = Boolean.TRUE.equals(c.get("skipped")) ? "skipped" : Boolean.TRUE.equals(c.get("passed")) ? "pass" : "**FAIL**";
            md.append("| ").append(c.get("name")).append(" | ").append(res).append(" | ")
                    .append(Json.str(c.get("details")).replace("\n", "<br/>").replace("|", "\\|")).append(" |\n");
        }
        report.put("markdown", md.toString());
        ctx.note("Validation " + (passed ? "passed" : "FAILED: " + blocking));
        return new Output().artifact("validation-report", report);
    }

    private static void check(List<Object> checks, List<String> blocking, String name, boolean passed, String details) {
        checks.add(Map.of("name", name, "passed", passed, "details", details == null ? "" : details));
        if (!passed) blocking.add(name + ": " + (details == null ? "" : details.split("\n")[0]));
    }
}
