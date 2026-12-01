package com.example.sdlc.agents;

import com.example.sdlc.engine.AgentContext;
import com.example.sdlc.governance.PolicyEngine;
import com.example.sdlc.model.Enums.RiskLevel;
import com.example.sdlc.playbook.Playbook;
import com.example.sdlc.playbook.Recipe;
import com.example.sdlc.util.Json;
import com.example.sdlc.workspace.FileChange;
import com.example.sdlc.workspace.Workspace;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Joins requirement and codebase knowledge: which modules, APIs, tables and data flows are touched,
 * what else depends on them (blast radius), every call site of a changed contract, whether each planned
 * edit is still applicable (drift detection, shift-left), and which changes will need human approval.
 */
public final class ImpactAnalysisAgent implements Agent {

    @Override
    public String name() {
        return "impact-analysis-agent";
    }

    @Override
    @SuppressWarnings("unchecked")
    public Output run(AgentContext ctx) {
        Map<String, Object> req = ctx.input("requirements");
        Map<String, Object> idx = ctx.input("codebase-index");
        Workspace ws = ctx.workspace();

        Map<String, Map<String, Object>> classes = new LinkedHashMap<>();
        Map<String, String> fileToClass = new LinkedHashMap<>();
        for (Object o : Json.list(idx.get("classes"))) {
            Map<String, Object> c = Json.map(o);
            classes.put(Json.str(c.get("name")), c);
            fileToClass.put(Json.str(c.get("file")), Json.str(c.get("name")));
        }

        List<Object> perIntent = new ArrayList<>();
        Set<String> modified = new LinkedHashSet<>();
        Set<String> created = new LinkedHashSet<>();
        List<Object> infeasible = new ArrayList<>();
        List<Object> policyPreview = new ArrayList<>();
        Set<String> blast = new LinkedHashSet<>();
        Set<String> flows = new LinkedHashSet<>();
        boolean schema = false;
        boolean apiChange = false;
        Map<String, String> anchorOwners = new LinkedHashMap<>();
        List<Object> conflicts = new ArrayList<>();
        PolicyEngine policy = ctx.run().policy();

        for (String intent : Json.strings(req.get("intents"))) {
            Recipe r = Playbook.require(intent);
            schema |= r.schemaChange();
            apiChange |= r.apiChanges().stream().anyMatch(a -> (a.startsWith("NEW") || a.startsWith("CHANGED")) && a.contains("/"));
            List<String> impactedClasses = new ArrayList<>();
            for (String f : r.impactedFiles()) {
                String cls = fileToClass.get(f);
                if (cls != null) impactedClasses.add(cls);
            }
            // blast radius: reverse dependencies of impacted classes
            Set<String> dependents = new LinkedHashSet<>();
            for (String cls : impactedClasses) dependents.addAll(reverseDeps(classes, cls));
            impactedClasses.forEach(dependents::remove);
            blast.addAll(dependents);
            for (String cls : impactedClasses) flows.addAll(dataFlows(classes, cls));

            // call sites of changed contracts (main + test code)
            List<Object> callSites = new ArrayList<>();
            for (String probe : r.callSiteProbes()) {
                for (String f : ws.listFiles(".java")) {
                    String[] lines = ws.read(f).split("\n");
                    for (int i = 0; i < lines.length; i++) {
                        if (lines[i].contains(probe)) callSites.add(f + ":" + (i + 1) + "  `" + probe + "`");
                    }
                }
            }

            // feasibility (dry-run every planned edit against the current code) + expected policy outcome
            List<FileChange> all = new ArrayList<>();
            for (Recipe.Task t : r.tasks()) all.addAll(t.changes().apply(Map.of()));
            for (FileChange c : all) {
                if (c.op() == FileChange.Op.CREATE) created.add(c.path());
                else modified.add(c.path());
                String problem = ws.dryRun(c);
                boolean createdInSet = all.stream().anyMatch(o -> o.op() == FileChange.Op.CREATE && o.path().equals(c.path()));
                if (problem != null && !(c.op() == FileChange.Op.APPEND && createdInSet)) {
                    infeasible.add(Map.of("intent", intent, "path", c.path(), "problem", problem));
                }
                if (c.anchor() != null) {
                    String key = c.path() + "#" + c.anchor();
                    String prev = anchorOwners.putIfAbsent(key, intent);
                    if (prev != null && !prev.equals(intent)) {
                        conflicts.add(Map.of("path", c.path(), "intents", List.of(prev, intent)));
                    }
                }
            }
            PolicyEngine.Verdict v = policy.evaluate(all);
            v.findings().forEach(f -> policyPreview.add(f.toJson()));

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("intent", intent);
            m.put("impactedClasses", impactedClasses);
            m.put("dependents", new ArrayList<>(dependents));
            m.put("callSites", callSites);
            m.put("apiChanges", r.apiChanges());
            m.put("schemaChange", r.schemaChange());
            m.put("expectedPolicyAction", v.action().name());
            perIntent.add(m);
        }

        RiskLevel risk = schema || apiChange ? RiskLevel.HIGH
                : (modified.size() > 3 ? RiskLevel.MEDIUM : RiskLevel.LOW);
        if (!infeasible.isEmpty()) risk = RiskLevel.CRITICAL;

        Map<String, Object> impact = new LinkedHashMap<>();
        impact.put("perIntent", perIntent);
        impact.put("filesModified", new ArrayList<>(modified));
        impact.put("filesCreated", new ArrayList<>(created));
        impact.put("blastRadius", new ArrayList<>(blast));
        impact.put("dataFlows", new ArrayList<>(flows));
        impact.put("schemaChange", schema);
        impact.put("publicApiChange", apiChange);
        impact.put("crossIntentConflicts", conflicts);
        impact.put("infeasibleChanges", infeasible);
        impact.put("feasible", infeasible.isEmpty());
        impact.put("expectedPolicyFindings", policyPreview);
        impact.put("riskLevel", risk.name());
        impact.put("markdown", markdown(impact));
        ctx.note("Impact: " + modified.size() + " modified, " + created.size() + " new files, blast radius "
                + blast + ", risk " + risk + (infeasible.isEmpty() ? "" : ", INFEASIBLE edits: " + infeasible.size()));
        return new Output().artifact("impact", impact);
    }

    private static Set<String> reverseDeps(Map<String, Map<String, Object>> classes, String target) {
        Set<String> out = new LinkedHashSet<>();
        Deque<String> q = new ArrayDeque<>(List.of(target));
        while (!q.isEmpty()) {
            String n = q.poll();
            for (Map<String, Object> c : classes.values()) {
                String name = Json.str(c.get("name"));
                if (Json.strings(c.get("dependsOn")).contains(n) && out.add(name)) q.add(name);
            }
        }
        return out;
    }

    /** controller/filter -> ... -> cls -> ... -> repository -> table. */
    private static List<String> dataFlows(Map<String, Map<String, Object>> classes, String cls) {
        List<String> flows = new ArrayList<>();
        List<String> entries = new ArrayList<>();
        for (Map<String, Object> c : classes.values()) {
            String role = Json.str(c.get("role"));
            String name = Json.str(c.get("name"));
            if ((role.equals("controller") || role.equals("filter")) && (name.equals(cls) || path(classes, name, cls) != null)) {
                entries.add(name);
            }
        }
        List<String> sinks = new ArrayList<>();
        for (Map<String, Object> c : classes.values()) {
            if ("repository".equals(c.get("role"))) {
                String name = Json.str(c.get("name"));
                if (name.equals(cls) || path(classes, cls, name) != null) sinks.add(name);
            }
        }
        for (String e : entries) {
            List<String> head = e.equals(cls) ? List.of(cls) : path(classes, e, cls);
            if (sinks.isEmpty()) {
                flows.add(String.join(" → ", head));
                continue;
            }
            for (String s : sinks) {
                List<String> tail = s.equals(cls) ? List.of(cls) : path(classes, cls, s);
                List<String> full = new ArrayList<>(head);
                full.addAll(tail.subList(1, tail.size()));
                String entity = Json.str(classes.get(s).get("entity"));
                String table = entity == null || classes.get(entity) == null ? null : Json.str(classes.get(entity).get("table"));
                flows.add(String.join(" → ", full) + (table == null ? "" : " → [" + table + "]"));
            }
        }
        return flows;
    }

    private static List<String> path(Map<String, Map<String, Object>> classes, String from, String to) {
        Map<String, String> parent = new LinkedHashMap<>();
        Deque<String> q = new ArrayDeque<>(List.of(from));
        parent.put(from, null);
        while (!q.isEmpty()) {
            String n = q.poll();
            if (n.equals(to)) {
                List<String> p = new ArrayList<>();
                for (String x = to; x != null; x = parent.get(x)) p.add(0, x);
                return p;
            }
            Map<String, Object> c = classes.get(n);
            if (c == null) continue;
            for (String d : Json.strings(c.get("dependsOn"))) {
                if (!parent.containsKey(d)) {
                    parent.put(d, n);
                    q.add(d);
                }
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static String markdown(Map<String, Object> m) {
        StringBuilder sb = new StringBuilder("# Impact analysis\n\n");
        sb.append("**Risk:** ").append(m.get("riskLevel")).append(" · schema change: ").append(m.get("schemaChange"))
                .append(" · public API change: ").append(m.get("publicApiChange")).append(" · feasible: ")
                .append(m.get("feasible")).append("\n\n");
        for (Object o : (List<Object>) m.get("perIntent")) {
            Map<String, Object> p = (Map<String, Object>) o;
            sb.append("## ").append(p.get("intent")).append("\n\n");
            sb.append("- Impacted: ").append(p.get("impactedClasses")).append('\n');
            sb.append("- Dependents (blast radius): ").append(p.get("dependents")).append('\n');
            sb.append("- API changes: ").append(p.get("apiChanges")).append('\n');
            sb.append("- Expected policy action: ").append(p.get("expectedPolicyAction")).append('\n');
            List<Object> cs = (List<Object>) p.get("callSites");
            if (!cs.isEmpty()) {
                sb.append("- Call sites to update:\n");
                for (Object c : cs) sb.append("  - ").append(c).append('\n');
            }
            sb.append('\n');
        }
        sb.append("## Data flows touched\n\n");
        for (Object f : (List<Object>) m.get("dataFlows")) sb.append("- ").append(f).append('\n');
        sb.append("\n## Files\n\n- Modified: ").append(m.get("filesModified")).append("\n- Created: ")
                .append(m.get("filesCreated")).append('\n');
        List<Object> inf = (List<Object>) m.get("infeasibleChanges");
        if (!inf.isEmpty()) {
            sb.append("\n## ⚠ Infeasible edits (code drifted)\n\n");
            for (Object o : inf) sb.append("- ").append(o).append('\n');
        }
        return sb.toString();
    }
}
