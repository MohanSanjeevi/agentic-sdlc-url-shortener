package com.example.sdlc.agents;

import com.example.sdlc.engine.AgentContext;
import com.example.sdlc.playbook.Playbook;
import com.example.sdlc.playbook.Recipe;
import com.example.sdlc.util.Json;
import com.example.sdlc.workspace.FileChange;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Generates unit/integration tests for the plan and builds the acceptance-criteria traceability matrix
 * (AC -> test file#method) by scanning "// Verifies AC-ID" markers in the test sources.
 */
public final class TestAgent implements Agent {

    private static final Pattern VERIFIES = Pattern.compile("//\\s*Verifies\\s+([A-Z]{2}-AC\\d+(?:\\s*,\\s*[A-Z]{2}-AC\\d+)*)[^\\n]*\\n\\s*@Test\\s*\\n\\s*void\\s+(\\w+)");

    @Override
    public String name() {
        return "test-agent";
    }

    @Override
    public Output run(AgentContext ctx) throws Exception {
        Map<String, Object> plan = ctx.input("plan");
        Map<String, Object> req = ctx.input("requirements");
        Map<String, Object> params = Json.map(plan.get("params"));

        List<FileChange> changes = new ArrayList<>();
        for (String id : Json.strings(plan.get("testTasks"))) {
            for (Recipe r : Playbook.all()) {
                for (Recipe.Task t : r.tasks(Recipe.Kind.TEST)) {
                    if (t.id().equals(id)) changes.addAll(t.changes().apply(params));
                }
            }
        }
        if (!changes.isEmpty()) ctx.applyChanges(changes, "Generated tests " + Json.strings(plan.get("testTasks")));

        Map<String, List<String>> trace = new LinkedHashMap<>();
        for (String f : ctx.workspace().listFiles(".java")) {
            if (!f.startsWith("src/test/")) continue;
            Matcher m = VERIFIES.matcher(ctx.workspace().read(f));
            while (m.find()) {
                for (String ac : m.group(1).split("\\s*,\\s*")) {
                    trace.computeIfAbsent(ac.trim(), k -> new ArrayList<>()).add(f.substring(f.lastIndexOf('/') + 1) + "#" + m.group(2));
                }
            }
        }
        List<Object> rows = new ArrayList<>();
        List<String> uncovered = new ArrayList<>();
        for (Object o : Json.list(req.get("acceptanceCriteria"))) {
            Map<String, Object> ac = Json.map(o);
            String id = Json.str(ac.get("id"));
            List<String> tests = trace.getOrDefault(id, List.of());
            if (tests.isEmpty()) uncovered.add(id);
            rows.add(Map.of("ac", id, "text", Json.str(ac.get("text")), "tests", tests));
        }
        Map<String, Object> matrix = new LinkedHashMap<>();
        matrix.put("generatedFiles", changes.stream().map(FileChange::path).toList());
        matrix.put("rows", rows);
        matrix.put("uncovered", uncovered);
        StringBuilder md = new StringBuilder("# Test traceability matrix\n\n| AC | Criterion | Tests |\n|---|---|---|\n");
        for (Object o : rows) {
            Map<String, Object> r = Json.map(o);
            List<String> t = Json.strings(r.get("tests"));
            md.append("| ").append(r.get("ac")).append(" | ").append(r.get("text")).append(" | ")
                    .append(t.isEmpty() ? "**MISSING**" : String.join("<br/>", t)).append(" |\n");
        }
        matrix.put("markdown", md.toString());
        return new Output().artifact("test-matrix", matrix);
    }
}
