package com.example.sdlc.model;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A recorded decision (design choice, approval, clarification, assumption, re-plan, rollback...).
 * Together with artifact lineage this is the run's decision lineage.
 */
public record Decision(String id, String stage, String type, String summary, String rationale,
                       String actor, List<String> inputs, Instant at) {

    public static Decision of(String stage, String type, String summary, String rationale, String actor,
                              List<String> inputs) {
        return new Decision(null, stage, type, summary, rationale, actor, inputs, Instant.now());
    }

    public Decision withId(String newId) {
        return new Decision(newId, stage, type, summary, rationale, actor, inputs, at);
    }

    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("stage", stage);
        m.put("type", type);
        m.put("summary", summary);
        m.put("rationale", rationale);
        m.put("actor", actor);
        m.put("inputs", inputs);
        m.put("at", at.toString());
        return m;
    }

    public static Decision fromJson(Map<String, Object> m) {
        return new Decision((String) m.get("id"), (String) m.get("stage"), (String) m.get("type"),
                (String) m.get("summary"), (String) m.get("rationale"), (String) m.get("actor"),
                com.example.sdlc.util.Json.strings(m.get("inputs")), Instant.parse((String) m.get("at")));
    }
}
