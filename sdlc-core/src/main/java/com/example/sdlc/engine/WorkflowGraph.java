package com.example.sdlc.engine;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Explicit dependency graph (DAG) of stages. Supports dynamic expansion (implementation tasks are added
 * after planning) and re-wiring of join nodes. Cycles are rejected; back-edges are modelled separately
 * as bounded {@link StageSpec.RemediationPolicy remediation} so the graph stays a DAG.
 */
public final class WorkflowGraph {

    private final Map<String, StageSpec> stages = new LinkedHashMap<>();

    public synchronized WorkflowGraph add(StageSpec s) {
        if (stages.containsKey(s.id)) throw new IllegalArgumentException("Duplicate stage " + s.id);
        stages.put(s.id, s);
        return this;
    }

    public synchronized void remove(String id) {
        stages.remove(id);
        for (StageSpec s : stages.values()) s.dependsOn.remove(id);
    }

    public synchronized StageSpec get(String id) {
        return stages.get(id);
    }

    public synchronized List<StageSpec> all() {
        return new ArrayList<>(stages.values());
    }

    public synchronized void addDependency(String stage, String dependsOn) {
        StageSpec s = stages.get(stage);
        if (s != null && !s.dependsOn.contains(dependsOn)) s.dependsOn.add(dependsOn);
    }

    public synchronized void setDependencies(String stage, List<String> deps) {
        StageSpec s = stages.get(stage);
        if (s == null) return;
        s.dependsOn.clear();
        s.dependsOn.addAll(deps);
    }

    /** Kahn's algorithm; throws if a dependency is missing or a cycle exists. */
    public synchronized List<String> topologicalOrder() {
        Map<String, Integer> indegree = new LinkedHashMap<>();
        for (StageSpec s : stages.values()) {
            indegree.putIfAbsent(s.id, 0);
            for (String d : s.dependsOn) {
                if (!stages.containsKey(d)) {
                    throw new IllegalStateException("Stage '" + s.id + "' depends on unknown stage '" + d + "'");
                }
                indegree.merge(s.id, 1, Integer::sum);
            }
        }
        Deque<String> q = new ArrayDeque<>();
        indegree.forEach((k, v) -> {
            if (v == 0) q.add(k);
        });
        List<String> order = new ArrayList<>();
        while (!q.isEmpty()) {
            String n = q.poll();
            order.add(n);
            for (StageSpec s : stages.values()) {
                if (s.dependsOn.contains(n) && indegree.merge(s.id, -1, Integer::sum) == 0) q.add(s.id);
            }
        }
        if (order.size() != stages.size()) {
            Set<String> cyclic = new LinkedHashSet<>(stages.keySet());
            order.forEach(cyclic::remove);
            throw new IllegalStateException("Dependency cycle among stages " + cyclic);
        }
        return order;
    }

    /** All stages that (transitively) depend on {@code id}. */
    public synchronized Set<String> downstreamOf(String id) {
        Set<String> out = new LinkedHashSet<>();
        Deque<String> q = new ArrayDeque<>(List.of(id));
        while (!q.isEmpty()) {
            String n = q.poll();
            for (StageSpec s : stages.values()) {
                if (s.dependsOn.contains(n) && out.add(s.id)) q.add(s.id);
            }
        }
        return out;
    }

    /** Mermaid flowchart of the graph, coloured by stage status. */
    public synchronized String toMermaid(Map<String, String> status) {
        StringBuilder sb = new StringBuilder("flowchart TD\n");
        for (StageSpec s : stages.values()) {
            sb.append("  ").append(node(s.id)).append("[\"").append(s.id).append("<br/><small>")
                    .append(status.getOrDefault(s.id, "PENDING")).append("</small>\"]\n");
        }
        for (StageSpec s : stages.values()) {
            for (String d : s.dependsOn) sb.append("  ").append(node(d)).append(" --> ").append(node(s.id)).append('\n');
            if (s.remediation != null) {
                for (String t : s.remediation.targets()) {
                    for (StageSpec x : stages.values()) {
                        if (x.id.startsWith(t)) {
                            sb.append("  ").append(node(s.id)).append(" -. remediate .-> ").append(node(x.id)).append('\n');
                        }
                    }
                }
            }
        }
        sb.append("  classDef ok fill:#d3f9d8,stroke:#2b8a3e;\n  classDef bad fill:#ffe3e3,stroke:#c92a2a;\n");
        sb.append("  classDef wait fill:#fff3bf,stroke:#e67700;\n");
        status.forEach((k, v) -> {
            if (!stages.containsKey(k)) return;
            String cls = switch (v) {
                case "SUCCEEDED", "SKIPPED" -> "ok";
                case "FAILED", "ROLLED_BACK" -> "bad";
                default -> "wait";
            };
            sb.append("  class ").append(node(k)).append(' ').append(cls).append(";\n");
        });
        return sb.toString();
    }

    private static String node(String id) {
        return id.replaceAll("[^A-Za-z0-9_]", "_");
    }
}
