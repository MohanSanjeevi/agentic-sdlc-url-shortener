package com.example.sdlc.agents;

import com.example.sdlc.engine.AgentContext;
import com.example.sdlc.model.Artifact;
import com.example.sdlc.model.Decision;
import com.example.sdlc.playbook.Playbook;
import com.example.sdlc.util.Json;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Release readiness (checklist, rollback plan, patch, sign-off) and the final engineering summary. */
public final class ReleaseAndSummaryAgents {

    private ReleaseAndSummaryAgents() {
    }

    public static final class ReleaseReadiness implements Agent {
        @Override
        public String name() {
            return "release-readiness-agent";
        }

        @Override
        public Output run(AgentContext ctx) throws Exception {
            Map<String, Object> validation = ctx.input("validation-report");
            Map<String, Object> design = ctx.input("design");
            Map<String, Object> impact = ctx.input("impact");
            Map<String, Object> plan = ctx.input("plan");
            Map<String, Object> matrix = ctx.input("test-matrix");

            List<Decision> decisions = ctx.run().decisions();
            long humanApprovals = decisions.stream().filter(d -> d.type().equals("APPROVAL")
                    && d.summary().startsWith("Approved") && !d.actor().contains("AUTO")).count();
            boolean schema = Boolean.TRUE.equals(impact.get("schemaChange"));
            boolean greenfield = Json.strings(design.get("intents")).stream()
                    .anyMatch(i -> Playbook.require(i).nature().equals("GREENFIELD"));
            boolean newApi = Json.list(design.get("apiChanges")).stream()
                    .anyMatch(a -> Json.str(Json.map(a).get("change")).startsWith("NEW"));

            String diff = ctx.workspace().diffAgainstOriginal();
            boolean protectedTouched = Json.list(impact.get("expectedPolicyFindings")).stream()
                    .anyMatch(f -> "REQUIRE_APPROVAL".equals(Json.map(f).get("action")));
            String auditProblem = com.example.sdlc.observability.AuditLog.verify(ctx.run().audit().file());

            List<Object> checklist = new ArrayList<>();
            checklist.add(item("Validation gate passed", Boolean.TRUE.equals(validation.get("passed"))));
            checklist.add(item("Every acceptance criterion traced to a test", Json.list(matrix.get("uncovered")).isEmpty()));
            checklist.add(item("Design reviewed (ADRs recorded)", !Json.list(design.get("adrs")).isEmpty()));
            checklist.add(item("Protected changes approved (" + humanApprovals + " approval decision(s))",
                    !protectedTouched || humanApprovals > 0));
            checklist.add(item("No destructive SQL in the change set (additive migration only)",
                    !java.util.regex.Pattern.compile("(?im)^\\+.*\\b(DROP|TRUNCATE)\\b").matcher(diff).find()));
            checklist.add(item("Rollback plan documented", true));
            checklist.add(item("Audit trail hash chain intact", auditProblem == null));
            Path rel = ctx.run().runDir().resolve("release");
            Files.createDirectories(rel);
            Files.writeString(rel.resolve("changes.patch"), diff, StandardCharsets.UTF_8);

            String bump = greenfield || newApi ? "MINOR" : "PATCH";
            String rollback = "1. Revert the release commit (`git revert`) or `git apply -R release/changes.patch`.\n"
                    + (schema ? "2. Schema change is additive (new table/column, IF NOT EXISTS); old code ignores it, so no down-migration is needed. Drop only after a full release cycle.\n" : "2. No schema change.\n")
                    + "3. Feature flags/config: see change note; disable via configuration where available.\n"
                    + "4. Watch after deploy: 5xx rate, 429 rate, redirect p99, `shortener.clicks.dropped`.";

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("versionBump", bump);
            m.put("checklist", checklist);
            m.put("rollbackPlan", rollback);
            m.put("patch", "release/changes.patch");
            m.put("changedFiles", validation.get("changedFiles"));
            m.put("tasks", Json.list(plan.get("tasks")).size());
            m.put("openRisks", design.get("risks"));
            StringBuilder md = new StringBuilder("# Release readiness\n\n**Proposed version bump:** ").append(bump)
                    .append("\n\n## Checklist\n\n");
            for (Object o : checklist) {
                Map<String, Object> c = Json.map(o);
                md.append("- [").append(Boolean.TRUE.equals(c.get("ok")) ? "x" : " ").append("] ").append(c.get("item")).append('\n');
            }
            md.append("\n## Rollback plan\n\n").append(rollback).append("\n\n## Patch\n\n`release/changes.patch` (")
                    .append(Json.list(validation.get("changedFiles")).size()).append(" files)\n");
            m.put("markdown", md.toString());
            return new Output().artifact("release-readiness", m);
        }

        private static Map<String, Object> item(String text, boolean ok) {
            return Map.of("item", text, "ok", ok);
        }
    }

    /** Final Engineering Summary: plan/rationale, artifacts, risks/trade-offs/validation, assumptions, limitations. */
    public static final class Summary implements Agent {
        @Override
        public String name() {
            return "summary-agent";
        }

        @Override
        public Output run(AgentContext ctx) throws Exception {
            Map<String, Object> req = ctx.input("requirements");
            Map<String, Object> design = ctx.input("design");
            Map<String, Object> plan = ctx.input("plan");
            Map<String, Object> impact = ctx.input("impact");
            Map<String, Object> validation = ctx.input("validation-report");
            Map<String, Object> release = ctx.input("release-readiness");
            Map<String, Object> matrix = ctx.input("test-matrix");

            StringBuilder sb = new StringBuilder();
            sb.append("# Final engineering summary\n\n");
            sb.append("| | |\n|---|---|\n");
            sb.append("| Run | `").append(ctx.runId()).append("` |\n");
            sb.append("| Scenario | ").append(ctx.scenario().type()).append(": ").append(ctx.scenario().title()).append(" |\n");
            sb.append("| Autonomy | ").append(ctx.run().options().autonomy()).append(" |\n");
            sb.append("| Build validation | ").append(validation.get("buildMode")).append(" |\n");
            sb.append("| Version bump | ").append(release.get("versionBump")).append(" |\n\n");

            sb.append("## 1. Plan and rationale\n\n").append(req.get("normalizedProblem")).append("\n\n");
            sb.append("Intents: ").append(design.get("intents")).append(". Impact risk: ").append(impact.get("riskLevel"))
                    .append(". Tasks executed in waves ").append(plan.get("parallelWaves")).append(".\n\n");
            for (Object o : Json.list(design.get("adrs"))) {
                Map<String, Object> a = Json.map(o);
                sb.append("- **").append(a.get("id")).append("**: ").append(a.get("decision")).append(" _(").append(a.get("consequences")).append(")_\n");
            }

            sb.append("\n## 2. Artifacts\n\n| Artifact | Version | Produced by | Derived from |\n|---|---|---|---|\n");
            for (Artifact a : ctx.run().artifacts().latestAll()) {
                sb.append("| `").append(a.key()).append("` | v").append(a.version()).append(" | ").append(a.producedBy())
                        .append(" | ").append(String.join(", ", a.derivedFrom())).append(" |\n");
            }
            sb.append("\nCode changes: `changes.diff` / `release/changes.patch` (").append(Json.list(validation.get("changedFiles")).size())
                    .append(" files). Sandbox: `workspace/`. Evidence: `audit.jsonl` (hash-chained), `lineage.md`, `graph.mmd`, `metrics.json`.\n\n");

            sb.append("## 3. Risks, trade-offs and validation\n\n| Risk | L | I | Mitigation |\n|---|---|---|---|\n");
            for (Object o : Json.list(design.get("risks"))) {
                Map<String, Object> r = Json.map(o);
                sb.append("| ").append(r.get("id")).append(" ").append(r.get("risk")).append(" | ").append(r.get("likelihood"))
                        .append(" | ").append(r.get("impact")).append(" | ").append(r.get("mitigation")).append(" |\n");
            }
            sb.append("\n").append(Json.str(validation.get("markdown")).replace("# Validation report", "### Validation")).append('\n');
            sb.append(Json.str(matrix.get("markdown")).replace("# Test traceability matrix", "### Traceability")).append('\n');

            sb.append("## 4. Human oversight\n\n| Decision | Stage | Summary | Actor |\n|---|---|---|---|\n");
            for (Decision d : ctx.run().decisions()) {
                if (List.of("APPROVAL", "CLARIFICATION", "REJECTION", "AMENDMENT", "ASSUMPTION", "REPLAN", "ROLLBACK").contains(d.type())) {
                    sb.append("| ").append(d.id()).append(" ").append(d.type()).append(" | ").append(d.stage()).append(" | ")
                            .append(d.summary().replace("|", "/")).append(" | ").append(d.actor()).append(" |\n");
                }
            }

            sb.append("\n## 5. Assumptions\n\n");
            for (Object o : Json.list(req.get("assumptions"))) sb.append("- ").append(o).append('\n');
            sb.append("\n## 6. Limitations\n\n");
            for (Object o : Json.list(req.get("outOfScope"))) sb.append("- Out of scope: ").append(o).append('\n');
            if (!"MAVEN".equals(validation.get("buildMode")) && Json.list(validation.get("checks")).stream()
                    .anyMatch(c -> Boolean.TRUE.equals(Json.map(c).get("skipped")))) {
                sb.append("- Tests were generated and traced but NOT executed in this run (build mode ")
                        .append(validation.get("buildMode")).append("); run with `--build maven` before merging.\n");
            }
            sb.append("- Code synthesis used ").append(ctx.llm().describe()).append(".\n");

            sb.append("\n## 7. Reliability metrics (at summary time)\n\n```json\n")
                    .append(Json.pretty(ctx.run().metrics().snapshot())).append("\n```\n");

            Files.writeString(ctx.run().runDir().resolve("SUMMARY.md"), sb.toString(), StandardCharsets.UTF_8);
            return new Output().artifact("summary", Map.of("file", "SUMMARY.md", "markdown", sb.toString()));
        }
    }
}
