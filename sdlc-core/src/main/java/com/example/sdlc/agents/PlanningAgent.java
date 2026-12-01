package com.example.sdlc.agents;

import com.example.sdlc.engine.AgentContext;
import com.example.sdlc.model.Decision;
import com.example.sdlc.playbook.Playbook;
import com.example.sdlc.playbook.Recipe;
import com.example.sdlc.util.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Task decomposition: turns the design into implementation tasks with explicit dependencies.
 * Adds file-conflict edges (two tasks editing the same file are serialized) so independent tasks can run
 * in parallel safely, computes parallel execution waves and checks every acceptance criterion is covered.
 * The orchestrator expands this plan into graph nodes (impl:&lt;task&gt;).
 */
public final class PlanningAgent implements Agent {

    @Override
    public String name() {
        return "planning-agent";
    }

    @Override
    public Output run(AgentContext ctx) {
        Map<String, Object> req = ctx.input("requirements");
        Map<String, Object> design = ctx.input("design");
        List<String> intents = Json.strings(design.get("intents"));

        List<Recipe.Task> impl = new ArrayList<>();
        List<Recipe.Task> tests = new ArrayList<>();
        List<Recipe.Task> docs = new ArrayList<>();
        Map<String, String> taskIntent = new LinkedHashMap<>();
        for (String id : intents) {
            Recipe r = Playbook.require(id);
            for (Recipe.Task t : r.tasks()) {
                taskIntent.put(t.id(), id);
                switch (t.kind()) {
                    case IMPL -> impl.add(t);
                    case TEST -> tests.add(t);
                    case DOC -> docs.add(t);
                }
            }
        }

        // dependencies: declared + file-conflict serialization (earlier task in plan order wins)
        Map<String, Set<String>> deps = new LinkedHashMap<>();
        List<Object> conflictEdges = new ArrayList<>();
        for (int i = 0; i < impl.size(); i++) {
            Recipe.Task t = impl.get(i);
            Set<String> d = new LinkedHashSet<>(t.dependsOn());
            for (int j = 0; j < i; j++) {
                Recipe.Task e = impl.get(j);
                boolean overlap = e.files().stream().anyMatch(t.files()::contains);
                if (overlap && !reaches(deps, t.id(), e.id(), d)) {
                    d.add(e.id());
                    conflictEdges.add(e.id() + " -> " + t.id() + " (shared file)");
                }
            }
            deps.put(t.id(), d);
        }

        // parallel waves (longest-path layering)
        Map<String, Integer> wave = new LinkedHashMap<>();
        for (Recipe.Task t : impl) wave.put(t.id(), depth(t.id(), deps, new LinkedHashMap<>()));
        Map<Integer, List<String>> waves = new java.util.TreeMap<>();
        wave.forEach((k, v) -> waves.computeIfAbsent(v, x -> new ArrayList<>()).add(k));

        // acceptance coverage
        Set<String> covered = new LinkedHashSet<>();
        for (Recipe.Task t : impl) covered.addAll(t.acs());
        for (Recipe.Task t : tests) covered.addAll(t.acs());
        List<String> uncovered = new ArrayList<>();
        for (Object o : Json.list(req.get("acceptanceCriteria"))) {
            String id = Json.str(Json.map(o).get("id"));
            if (!covered.contains(id)) uncovered.add(id);
        }

        List<Object> taskList = new ArrayList<>();
        for (Recipe.Task t : impl) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", t.id());
            m.put("intent", taskIntent.get(t.id()));
            m.put("title", t.title());
            m.put("files", t.files());
            m.put("dependsOn", new ArrayList<>(deps.get(t.id())));
            m.put("acceptance", t.acs());
            m.put("wave", wave.get(t.id()));
            taskList.add(m);
        }
        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("tasks", taskList);
        plan.put("testTasks", tests.stream().map(Recipe.Task::id).toList());
        plan.put("docTasks", docs.stream().map(Recipe.Task::id).toList());
        plan.put("conflictEdges", conflictEdges);
        List<Object> waveList = new ArrayList<>();
        waves.forEach((k, v) -> waveList.add(v));
        plan.put("parallelWaves", waveList);
        plan.put("uncoveredAcceptance", uncovered);
        plan.put("params", design.get("params"));
        plan.put("markdown", markdown(plan));

        return new Output().artifact("plan", plan)
                .decision(Decision.of(ctx.stageId(), "PLAN", impl.size() + " implementation task(s) in " + waves.size()
                                + " wave(s); " + tests.size() + " test task(s); " + docs.size() + " doc task(s)",
                        conflictEdges.isEmpty() ? "No shared-file conflicts" : "Serialized: " + conflictEdges, name(),
                        ctx.consumedRefs()));
    }

    private static boolean reaches(Map<String, Set<String>> deps, String from, String to, Set<String> current) {
        for (String d : current) {
            if (d.equals(to)) return true;
            if (deps.containsKey(d) && reaches(deps, d, to, deps.get(d))) return true;
        }
        return false;
    }

    private static int depth(String id, Map<String, Set<String>> deps, Map<String, Integer> memo) {
        if (memo.containsKey(id)) return memo.get(id);
        int d = 0;
        for (String p : deps.getOrDefault(id, Set.of())) d = Math.max(d, depth(p, deps, memo) + 1);
        memo.put(id, d);
        return d;
    }

    @SuppressWarnings("unchecked")
    private static String markdown(Map<String, Object> p) {
        StringBuilder sb = new StringBuilder("# Implementation plan\n\n| Task | Intent | Title | Depends on | Wave | AC |\n|---|---|---|---|---|---|\n");
        for (Object o : (List<Object>) p.get("tasks")) {
            Map<String, Object> t = (Map<String, Object>) o;
            sb.append("| ").append(t.get("id")).append(" | ").append(t.get("intent")).append(" | ").append(t.get("title"))
                    .append(" | ").append(t.get("dependsOn")).append(" | ").append(t.get("wave")).append(" | ")
                    .append(t.get("acceptance")).append(" |\n");
        }
        sb.append("\n**Parallel waves:** ").append(p.get("parallelWaves")).append("\n\n");
        sb.append("**Test tasks:** ").append(p.get("testTasks")).append(" · **Doc tasks:** ").append(p.get("docTasks")).append("\n\n");
        sb.append("**Shared-file serialization:** ").append(p.get("conflictEdges")).append("\n\n");
        sb.append("```mermaid\nflowchart LR\n");
        for (Object o : (List<Object>) p.get("tasks")) {
            Map<String, Object> t = (Map<String, Object>) o;
            String id = String.valueOf(t.get("id")).replace("-", "_");
            sb.append("  ").append(id).append("[\"").append(t.get("id")).append(": ").append(t.get("title")).append("\"]\n");
            for (Object d : (List<Object>) t.get("dependsOn")) {
                sb.append("  ").append(String.valueOf(d).replace("-", "_")).append(" --> ").append(id).append('\n');
            }
        }
        sb.append("```\n");
        return sb.toString();
    }
}
