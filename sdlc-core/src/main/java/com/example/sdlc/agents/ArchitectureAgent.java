package com.example.sdlc.agents;

import com.example.sdlc.engine.AgentContext;
import com.example.sdlc.model.Decision;
import com.example.sdlc.playbook.Playbook;
import com.example.sdlc.playbook.Recipe;
import com.example.sdlc.util.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Architecture & design: components, API/schema contract changes, ADRs with alternatives, and a risk
 * register. Reviewer feedback (from a rejected design review) is interpreted into design parameters
 * and recorded as a new ADR, so every design change is traceable to who asked for it and why.
 */
public final class ArchitectureAgent implements Agent {

    @Override
    public String name() {
        return "architecture-agent";
    }

    @Override
    public Output run(AgentContext ctx) {
        Output out = new Output();
        Map<String, Object> req = ctx.input("requirements");
        Map<String, Object> impact = ctx.input("impact");
        List<String> intents = Json.strings(req.get("intents"));

        Map<String, Object> params = new LinkedHashMap<>();
        List<Object> components = new ArrayList<>();
        List<Object> api = new ArrayList<>();
        List<Object> adrs = new ArrayList<>();
        List<Object> risks = new ArrayList<>();
        List<String> schemaChanges = new ArrayList<>();

        for (String id : intents) {
            Recipe r = Playbook.require(id);
            r.components().forEach(c -> components.add(Map.of("intent", id, "component", c)));
            r.apiChanges().forEach(a -> api.add(Map.of("intent", id, "change", a)));
            if (r.schemaChange()) schemaChanges.add(id + ": additive schema change (see tasks)");
            for (Recipe.Adr a : r.adrs()) {
                adrs.add(adr(a.id(), a.title(), a.context(), a.options(), a.decision(), a.consequences(), id));
                out.decision(Decision.of(ctx.stageId(), "DESIGN", a.id() + ": " + a.decision(), a.consequences(), name(),
                        ctx.consumedRefs()));
            }
            for (Recipe.Risk k : r.risks()) {
                risks.add(Map.of("id", k.id(), "risk", k.description(), "likelihood", k.likelihood(),
                        "impact", k.impact(), "mitigation", k.mitigation()));
            }
        }
        if (!Json.list(impact.get("crossIntentConflicts")).isEmpty()) {
            risks.add(Map.of("id", "R-X-1", "risk", "Two intents edit the same code region", "likelihood", "HIGH",
                    "impact", "MEDIUM", "mitigation", "Planner serializes the conflicting tasks"));
        }
        risks.add(Map.of("id", "R-X-2", "risk", "Code drift between analysis and implementation", "likelihood", "LOW",
                "impact", "MEDIUM", "mitigation", "Anchored edits fail loudly; whitespace-tolerant fallback; full rollback"));

        // Interpret reviewer feedback from a rejected design review (non-linear loop back into design).
        String fb = ctx.feedback();
        if (fb != null && fb.startsWith("Reviewer feedback")) {
            String lower = fb.toLowerCase(Locale.ROOT);
            List<String> applied = new ArrayList<>();
            if (lower.matches("(?s).*(private|ssrf|internal|metadata|localhost).*")) {
                params.put("ssrfGuard", true);
                applied.add("enable SSRF guard: never probe private/loopback/link-local destinations");
            }
            if (applied.isEmpty()) applied.add("recorded as constraint (no automatic design parameter matched)");
            adrs.add(adr("ADR-REVIEW-1", "Design review constraint",
                    "Design review rejected the previous version: " + fb, List.of("Keep previous design", "Apply reviewer constraint"),
                    "Apply reviewer constraint: " + String.join("; ", applied),
                    "Design version superseded; downstream stages consume the new version only", "review"));
            out.decision(Decision.of(ctx.stageId(), "DESIGN", "Applied reviewer feedback: " + String.join("; ", applied),
                    fb, name(), ctx.consumedRefs()));
            risks.removeIf(r -> "R-LH-1".equals(Json.map(r).get("id")) && Boolean.TRUE.equals(params.get("ssrfGuard")));
            if (Boolean.TRUE.equals(params.get("ssrfGuard"))) {
                risks.add(Map.of("id", "R-LH-1", "risk", "SSRF via server-side probing", "likelihood", "LOW",
                        "impact", "HIGH", "mitigation", "MITIGATED: private/local addresses skipped, redirects not followed"));
            }
        }

        String riskLevel = Json.str(impact.get("riskLevel"));
        Map<String, Object> design = new LinkedHashMap<>();
        design.put("intents", intents);
        design.put("params", params);
        design.put("components", components);
        design.put("apiChanges", api);
        design.put("schemaChanges", schemaChanges);
        design.put("adrs", adrs);
        design.put("risks", risks);
        design.put("riskLevel", riskLevel);
        design.put("dataFlows", impact.get("dataFlows"));
        design.put("markdown", markdown(design));
        return out.artifact("design", design);
    }

    private static Map<String, Object> adr(String id, String title, String context, List<String> options, String decision,
                                           String consequences, String intent) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("intent", intent);
        m.put("title", title);
        m.put("context", context);
        m.put("options", options);
        m.put("decision", decision);
        m.put("consequences", consequences);
        return m;
    }

    @SuppressWarnings("unchecked")
    private static String markdown(Map<String, Object> d) {
        StringBuilder sb = new StringBuilder("# Design\n\n**Risk level:** ").append(d.get("riskLevel"))
                .append(" · **Parameters:** ").append(d.get("params")).append("\n\n## Components\n\n");
        for (Object o : (List<Object>) d.get("components")) {
            Map<String, Object> c = (Map<String, Object>) o;
            sb.append("- [").append(c.get("intent")).append("] ").append(c.get("component")).append('\n');
        }
        sb.append("\n## API / contract changes\n\n");
        for (Object o : (List<Object>) d.get("apiChanges")) sb.append("- ").append(((Map<?, ?>) o).get("change")).append('\n');
        sb.append("\n## Schema changes\n\n");
        for (Object o : (List<Object>) d.get("schemaChanges")) sb.append("- ").append(o).append('\n');
        sb.append("\n## Data flows\n\n");
        for (Object o : (List<Object>) d.get("dataFlows")) sb.append("- ").append(o).append('\n');
        sb.append("\n## Architecture decision records\n\n");
        for (Object o : (List<Object>) d.get("adrs")) {
            Map<String, Object> a = (Map<String, Object>) o;
            sb.append("### ").append(a.get("id")).append(" ").append(a.get("title")).append("\n\n")
                    .append("- **Context:** ").append(a.get("context")).append('\n')
                    .append("- **Options:** ").append(a.get("options")).append('\n')
                    .append("- **Decision:** ").append(a.get("decision")).append('\n')
                    .append("- **Consequences:** ").append(a.get("consequences")).append("\n\n");
        }
        sb.append("## Risk register\n\n| Id | Risk | L | I | Mitigation |\n|---|---|---|---|---|\n");
        for (Object o : (List<Object>) d.get("risks")) {
            Map<String, Object> r = (Map<String, Object>) o;
            sb.append("| ").append(r.get("id")).append(" | ").append(r.get("risk")).append(" | ").append(r.get("likelihood"))
                    .append(" | ").append(r.get("impact")).append(" | ").append(r.get("mitigation")).append(" |\n");
        }
        return sb.toString();
    }
}
