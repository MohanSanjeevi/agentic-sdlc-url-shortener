package com.example.sdlc.governance;

import com.example.sdlc.util.Json;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Replays decisions written in the scenario file so demos are reproducible. Every decision is
 * labelled channel=SCRIPTED in the audit trail so it is never mistaken for a live human approval.
 * Unscripted requests are approved with an explicit "scripted default" note.
 */
public final class ScriptedApprovalGateway implements Approvals.Gateway {

    private final Map<String, Deque<Map<String, Object>>> byKey = new LinkedHashMap<>();
    private final Map<String, String> clarifications;
    private final String approver;

    public ScriptedApprovalGateway(List<Map<String, Object>> scripted, Map<String, String> clarifications,
                                   String approver) {
        for (Map<String, Object> s : scripted) {
            String key = Json.str(s.get("kind")) + "|" + Json.str(s.getOrDefault("stage", "*"));
            byKey.computeIfAbsent(key, k -> new ArrayDeque<>()).add(s);
        }
        this.clarifications = clarifications;
        this.approver = approver;
    }

    @Override
    public synchronized Approvals.Decision request(Approvals.Request r) {
        if (r.kind() == Approvals.Kind.CLARIFICATION) {
            Map<String, String> answers = new LinkedHashMap<>();
            for (Object q : Json.list(r.details().get("questions"))) {
                String id = Json.str(Json.map(q).get("id"));
                if (clarifications.containsKey(id)) answers.put(id, clarifications.get(id));
            }
            return new Approvals.Decision(true, approver, "Scripted clarification answers", answers, "SCRIPTED");
        }
        List<String> keys = new ArrayList<>(List.of(r.kind().name() + "|" + r.stage(), r.kind().name() + "|*"));
        for (String k : keys) {
            Deque<Map<String, Object>> q = byKey.get(k);
            if (q != null && !q.isEmpty()) {
                Map<String, Object> s = q.poll();
                boolean ok = !"REJECT".equalsIgnoreCase(Json.str(s.get("decision")));
                return new Approvals.Decision(ok, Json.str(s.getOrDefault("approver", approver)),
                        Json.str(s.getOrDefault("comment", "")), Map.of(), "SCRIPTED");
            }
        }
        return Approvals.Decision.approve(approver, "scripted default (no scripted decision for this request)",
                "SCRIPTED");
    }
}
