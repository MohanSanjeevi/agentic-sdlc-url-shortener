package com.example.sdlc.model;

import com.example.sdlc.util.Json;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A requirement to deliver plus (for reproducible demos) scripted human interactions and fault injection.
 * In interactive / API mode the scripted parts are ignored and a real human answers.
 */
public record Scenario(
        String id,
        Enums.ScenarioType type,
        String title,
        String requirement,
        List<Map<String, Object>> scriptedApprovals,
        Map<String, String> scriptedClarifications,
        List<Map<String, Object>> events,
        List<String> chaos) {

    public static Scenario load(Path file) throws IOException {
        return fromJson(Json.parseObject(Files.readString(file)));
    }

    public static Scenario fromJson(Map<String, Object> m) {
        List<Map<String, Object>> approvals = new ArrayList<>();
        for (Object o : Json.list(m.get("scriptedApprovals"))) approvals.add(Json.map(o));
        Map<String, String> clar = new LinkedHashMap<>();
        Json.map(m.get("scriptedClarifications")).forEach((k, v) -> clar.put(k, String.valueOf(v)));
        List<Map<String, Object>> events = new ArrayList<>();
        for (Object o : Json.list(m.get("events"))) events.add(Json.map(o));
        return new Scenario(
                Json.str(m.get("id")),
                Enums.ScenarioType.valueOf(Json.str(m.getOrDefault("type", "BROWNFIELD"))),
                Json.str(m.get("title")),
                Json.str(m.get("requirement")),
                approvals, clar, events, Json.strings(m.get("chaos")));
    }

    public Scenario withChaos(List<String> extra) {
        List<String> c = new ArrayList<>(chaos);
        c.addAll(extra);
        return new Scenario(id, type, title, requirement, scriptedApprovals, scriptedClarifications, events, c);
    }

    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("type", type.name());
        m.put("title", title);
        m.put("requirement", requirement);
        m.put("scriptedApprovals", scriptedApprovals);
        m.put("scriptedClarifications", scriptedClarifications);
        m.put("events", events);
        m.put("chaos", chaos);
        return m;
    }
}
