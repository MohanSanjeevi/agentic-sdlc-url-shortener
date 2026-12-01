package com.example.sdlc.engine;

import com.example.sdlc.model.Artifact;
import com.example.sdlc.model.Decision;
import com.example.sdlc.model.Enums.RunStatus;
import com.example.sdlc.util.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Durable run state (state.json), written atomically after every transition. Enables resume. */
public final class Checkpoints {

    private Checkpoints() {
    }

    public static synchronized void save(RunContext ctx) throws IOException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("runId", ctx.runId);
        m.put("status", ctx.status.name());
        m.put("stopReason", ctx.stopReason);
        m.put("savedAt", Instant.now().toString());
        m.put("scenario", ctx.scenario.toJson());
        m.put("options", ctx.options.toJson());
        Map<String, Object> stages = new LinkedHashMap<>();
        for (StageSpec s : ctx.graph.all()) stages.put(s.id(), ctx.record(s.id()).toJson());
        m.put("stages", stages);
        List<Object> arts = new ArrayList<>();
        for (Artifact a : ctx.artifacts.allVersions()) arts.add(a.toJson());
        m.put("artifacts", arts);
        List<Object> decs = new ArrayList<>();
        for (Decision d : ctx.decisions()) decs.add(d.toJson());
        m.put("decisions", decs);
        m.put("feedback", new LinkedHashMap<>(ctx.feedback));
        m.put("remediationCycles", new LinkedHashMap<>(ctx.remediationCycles));
        m.put("amendments", ctx.amendments());
        Path tmp = ctx.runDir.resolve("state.json.tmp");
        Files.writeString(tmp, Json.pretty(m), StandardCharsets.UTF_8);
        Files.move(tmp, ctx.runDir.resolve("state.json"), StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE);
    }

    public static Map<String, Object> read(Path runDir) throws IOException {
        return Json.parseObject(Files.readString(runDir.resolve("state.json"), StandardCharsets.UTF_8));
    }

    /** Restores artifacts, decisions and feedback into a freshly built context. */
    static void restoreInto(RunContext ctx, Map<String, Object> state) {
        for (Object o : Json.list(state.get("artifacts"))) {
            Map<String, Object> a = Json.map(o);
            ctx.artifacts.restore(new Artifact((String) a.get("key"), ((Number) a.get("version")).intValue(),
                    a.get("data"), (String) a.get("producedBy"), Instant.parse((String) a.get("createdAt")),
                    (String) a.get("hash"), Json.strings(a.get("derivedFrom"))));
        }
        for (Object o : Json.list(state.get("decisions"))) {
            ctx.decisions.add(Decision.fromJson(Json.map(o)));
        }
        ctx.decisionSeq.set(ctx.decisions.size());
        Json.map(state.get("feedback")).forEach((k, v) -> ctx.feedback.put(k, String.valueOf(v)));
        Json.map(state.get("remediationCycles")).forEach((k, v) -> ctx.remediationCycles.put(k, ((Number) v).intValue()));
        ctx.amendments.addAll(Json.strings(state.get("amendments")));
    }

    static void restoreStages(RunContext ctx, Map<String, Object> state) {
        Map<String, Object> stages = Json.map(state.get("stages"));
        stages.forEach((id, rec) -> {
            if (ctx.graph.get(id) != null) ctx.records.put(id, StageRecord.fromJson(Json.map(rec)));
        });
        ctx.status = RunStatus.RUNNING;
    }
}
