package com.example.sdlc.engine;

import com.example.sdlc.model.Enums.StageStatus;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** Mutable execution state of one stage (persisted in checkpoints). */
public final class StageRecord {

    volatile StageStatus status = StageStatus.PENDING;
    int executions;
    int reviewCycles;
    String lastError;
    String agentUsed;
    Instant startedAt;
    Instant finishedAt;
    /** artifact key -> version consumed by the last successful execution (lineage). */
    final Map<String, Integer> consumed = new LinkedHashMap<>();
    final Map<String, Integer> produced = new LinkedHashMap<>();

    public StageStatus status() {
        return status;
    }

    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", status.name());
        m.put("executions", executions);
        m.put("reviewCycles", reviewCycles);
        m.put("lastError", lastError);
        m.put("agentUsed", agentUsed);
        m.put("startedAt", startedAt == null ? null : startedAt.toString());
        m.put("finishedAt", finishedAt == null ? null : finishedAt.toString());
        m.put("consumed", new LinkedHashMap<>(consumed));
        m.put("produced", new LinkedHashMap<>(produced));
        return m;
    }

    static StageRecord fromJson(Map<String, Object> m) {
        StageRecord r = new StageRecord();
        r.status = StageStatus.valueOf((String) m.get("status"));
        if (r.status == StageStatus.RUNNING || r.status == StageStatus.AWAITING_APPROVAL) {
            r.status = StageStatus.PENDING; // interrupted mid-flight: re-execute (stages are idempotent)
        }
        r.executions = ((Number) m.get("executions")).intValue();
        r.reviewCycles = ((Number) m.get("reviewCycles")).intValue();
        r.lastError = (String) m.get("lastError");
        r.agentUsed = (String) m.get("agentUsed");
        com.example.sdlc.util.Json.map(m.get("consumed")).forEach((k, v) -> r.consumed.put(k, ((Number) v).intValue()));
        com.example.sdlc.util.Json.map(m.get("produced")).forEach((k, v) -> r.produced.put(k, ((Number) v).intValue()));
        return r;
    }
}
