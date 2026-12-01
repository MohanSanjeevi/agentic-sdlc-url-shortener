package com.example.sdlc.engine;

import com.example.sdlc.governance.Approvals;
import com.example.sdlc.governance.PolicyEngine;
import com.example.sdlc.llm.LlmClient;
import com.example.sdlc.model.Scenario;
import com.example.sdlc.observability.AuditLog;
import com.example.sdlc.pipeline.SdlcPipeline;
import com.example.sdlc.util.Json;
import com.example.sdlc.workspace.Workspace;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/** Factory for new and resumed runs. */
public final class Runs {

    private Runs() {
    }

    public static Orchestrator start(Scenario scenario, RunOptions options, Approvals.Gateway gateway, LlmClient llm)
            throws IOException {
        String runId = scenario.id() + "-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"));
        Path runDir = options.runsDir().resolve(runId);
        Files.createDirectories(runDir);
        Workspace ws = Workspace.createFrom(options.targetRepo(), runDir.resolve("workspace"));
        AuditLog audit = new AuditLog(runDir.resolve("audit.jsonl"), runId, options.echoAudit());
        RunContext ctx = new RunContext(runId, scenario, options, runDir, SdlcPipeline.build(), audit, ws, gateway,
                new PolicyEngine(), llm);
        audit.record("RUN_CREATED", null, "orchestrator", "workspace=" + ws.root() + " llm=" + llm.describe(),
                Map.of("scenario", scenario.toJson()));
        return new Orchestrator(ctx).onStageSucceeded(SdlcPipeline::expand);
    }

    /** Re-hydrates a paused / interrupted run from its checkpoint and continues where it stopped. */
    public static Orchestrator resume(Path runDir, Approvals.Gateway gateway, LlmClient llm, boolean echo) throws IOException {
        Map<String, Object> state = Checkpoints.read(runDir);
        Scenario scenario = Scenario.fromJson(Json.map(state.get("scenario")));
        RunOptions options = RunOptions.fromJson(Json.map(state.get("options")), echo);
        Workspace ws = Workspace.attach(options.targetRepo(), runDir.resolve("workspace"));
        AuditLog audit = new AuditLog(runDir.resolve("audit.jsonl"), (String) state.get("runId"), echo);
        RunContext ctx = new RunContext((String) state.get("runId"), scenario, options, runDir, SdlcPipeline.build(), audit,
                ws, gateway, new PolicyEngine(), llm);
        Checkpoints.restoreInto(ctx, state);
        SdlcPipeline.expandFromPlan(ctx);
        Checkpoints.restoreStages(ctx, state);
        Files.deleteIfExists(runDir.resolve("STOP"));
        audit.record("RUN_RESUMED", null, "operator", "Resumed from checkpoint saved at " + state.get("savedAt")
                + " (previous status " + state.get("status") + ")");
        return new Orchestrator(ctx).onStageSucceeded(SdlcPipeline::expand);
    }
}
