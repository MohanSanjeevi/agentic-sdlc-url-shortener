package com.example.sdlc.engine;

import com.example.sdlc.model.Artifact;
import com.example.sdlc.util.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Writes the run's evidence pack: artifacts, lineage, graph, diff, metrics. */
final class RunReports {

    private RunReports() {
    }

    static void write(RunContext ctx) throws IOException {
        Path dir = ctx.runDir;
        Path arts = dir.resolve("artifacts");
        Files.createDirectories(arts);
        for (Artifact a : ctx.artifacts.latestAll()) {
            String file = a.key().replaceAll("[^A-Za-z0-9_.-]", "_");
            Files.writeString(arts.resolve(file + ".json"), Json.pretty(a.toJson()), StandardCharsets.UTF_8);
            if (a.data() instanceof Map<?, ?> m && m.get("markdown") != null) {
                Files.writeString(arts.resolve(file + ".md"), String.valueOf(m.get("markdown")), StandardCharsets.UTF_8);
            }
        }
        Files.writeString(dir.resolve("graph.mmd"), ctx.graph.toMermaid(ctx.stageStatuses()), StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("metrics.json"), Json.pretty(ctx.metrics.snapshot()), StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("lineage.md"), lineage(ctx), StandardCharsets.UTF_8);
        String diff = ctx.workspace.diffAgainstOriginal();
        Files.writeString(dir.resolve("changes.diff"), diff, StandardCharsets.UTF_8);
        if (ctx.status != com.example.sdlc.model.Enums.RunStatus.COMPLETED
                && ctx.status != com.example.sdlc.model.Enums.RunStatus.PAUSED) {
            Files.writeString(dir.resolve("INCIDENT.md"), incident(ctx), StandardCharsets.UTF_8);
        }
    }

    private static final java.util.Set<String> INCIDENT_EVENTS = java.util.Set.of("ATTEMPT_FAILED", "RETRY", "FALLBACK",
            "STAGE_FAILED", "POLICY_VIOLATION", "SAFE_STOP", "ROLLBACK", "REMEDIATION", "REMEDIATION_EXHAUSTED",
            "STAGE_REJECTED", "CHAOS_INJECTED", "APPROVAL_REJECTED", "RUN_FINISHED");

    private static String incident(RunContext ctx) {
        StringBuilder sb = new StringBuilder("# Incident report: run ").append(ctx.runId).append("\n\n");
        sb.append("**Status:** ").append(ctx.status).append("  \n**Reason:** ")
                .append(ctx.stopReason == null ? "see timeline" : ctx.stopReason).append("\n\n");
        sb.append("## Timeline\n\n| # | Time | Event | Stage | Detail |\n|---|---|---|---|---|\n");
        for (Map<String, Object> e : ctx.audit.events()) {
            if (!INCIDENT_EVENTS.contains(String.valueOf(e.get("type")))) continue;
            sb.append("| ").append(e.get("seq")).append(" | ").append(e.get("ts")).append(" | ").append(e.get("type"))
                    .append(" | ").append(e.get("stage") == null ? "-" : e.get("stage")).append(" | ")
                    .append(esc(String.valueOf(e.get("message")))).append(" |\n");
        }
        sb.append("\n## State after the incident\n\n");
        sb.append("- Workspace rolled back to baseline: ").append(ctx.workspace.changedFiles().isEmpty() ? "yes (no differences from the original repository)" : "NO: " + ctx.workspace.changedFiles()).append('\n');
        sb.append("- Attempted changes preserved as evidence: `attempted-changes.diff`\n");
        sb.append("- Original repository untouched (agents only write to the sandbox)\n");
        sb.append("- Audit trail: `audit.jsonl` (verify with `verify-audit`)\n\n");
        sb.append("## Recommended next action\n\n");
        sb.append(switch (ctx.status) {
            case SAFE_STOPPED -> "A guardrail was breached. Review the POLICY_VIOLATION findings, fix the root cause (agent/playbook or prompt), then start a new run. Do not resume this run.";
            case REJECTED -> "A human rejected the change. Address the reviewer feedback in the requirement or design and start a new run.";
            default -> "Rebase the affected task on the current code (the target changed after analysis), then start a new run. Impact analysis will re-check feasibility before any edit.";
        }).append('\n');
        return sb.toString();
    }

    private static String lineage(RunContext ctx) {
        StringBuilder sb = new StringBuilder("# Artifact & decision lineage — run ").append(ctx.runId).append("\n\n");
        sb.append("## Artifact versions\n\n| Artifact | Produced by | Derived from | Hash |\n|---|---|---|---|\n");
        for (Artifact a : ctx.artifacts.allVersions()) {
            sb.append("| `").append(a.ref()).append("` | ").append(a.producedBy()).append(" | ")
                    .append(a.derivedFrom().isEmpty() ? "—" : String.join(", ", a.derivedFrom()))
                    .append(" | `").append(a.hash()).append("` |\n");
        }
        sb.append("\n## Decisions\n\n| Id | Stage | Type | Summary | Actor |\n|---|---|---|---|---|\n");
        ctx.decisions().forEach(d -> sb.append("| ").append(d.id()).append(" | ").append(d.stage()).append(" | ")
                .append(d.type()).append(" | ").append(esc(d.summary())).append(" | ").append(esc(d.actor())).append(" |\n"));
        sb.append("\n## Stage records\n\n| Stage | Status | Executions | Agent | Consumed |\n|---|---|---|---|---|\n");
        for (StageSpec s : ctx.graph.all()) {
            StageRecord r = ctx.record(s.id());
            Map<String, Integer> c = new LinkedHashMap<>(r.consumed);
            sb.append("| ").append(s.id()).append(" | ").append(r.status).append(" | ").append(r.executions)
                    .append(" | ").append(r.agentUsed == null ? "—" : r.agentUsed).append(" | ")
                    .append(c.isEmpty() ? "—" : c.toString()).append(" |\n");
        }
        return sb.toString();
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("|", "\\|").replace("\n", " ");
    }

    static List<String> files() {
        return List.of("state.json", "audit.jsonl", "graph.mmd", "metrics.json", "lineage.md", "changes.diff", "artifacts/");
    }
}
