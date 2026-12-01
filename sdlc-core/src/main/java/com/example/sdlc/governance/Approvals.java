package com.example.sdlc.governance;

import com.example.sdlc.model.Enums.Autonomy;
import com.example.sdlc.model.Enums.RiskLevel;

import java.util.LinkedHashMap;
import java.util.Map;

/** Human-in-the-loop types: requests, decisions and the autonomy policy that decides when to ask. */
public final class Approvals {

    private Approvals() {
    }

    public enum Kind {
        /** Blocking questions on an ambiguous requirement. */
        CLARIFICATION,
        /** Review of a stage output (e.g. architecture / design). */
        OUTPUT_REVIEW,
        /** A change set touching protected paths (schema, build, config). */
        PROTECTED_CHANGE,
        /** Final release sign-off. */
        RELEASE_SIGNOFF
    }

    public record Request(String id, String runId, String stage, Kind kind, RiskLevel risk, String summary,
                          Map<String, Object> details) {

        public Map<String, Object> toJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("runId", runId);
            m.put("stage", stage);
            m.put("kind", kind.name());
            m.put("risk", risk.name());
            m.put("summary", summary);
            m.put("details", details);
            return m;
        }
    }

    public record Decision(boolean approved, String approver, String comment, Map<String, String> answers,
                           String channel) {

        public static Decision approve(String approver, String comment, String channel) {
            return new Decision(true, approver, comment, Map.of(), channel);
        }

        public static Decision reject(String approver, String comment, String channel) {
            return new Decision(false, approver, comment, Map.of(), channel);
        }

        public Map<String, Object> toJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("approved", approved);
            m.put("approver", approver);
            m.put("comment", comment);
            m.put("answers", answers);
            m.put("channel", channel);
            return m;
        }
    }

    /** Where decisions come from: console, REST API, or a script for reproducible demos. */
    public interface Gateway {
        Decision request(Request request) throws InterruptedException;
    }

    /**
     * Controlled autonomy: decides whether a human must be asked.
     * Release sign-off, CRITICAL risk and blocking clarifications always go to a human.
     */
    public record Policy(Autonomy autonomy) {

        public boolean requiresHuman(Kind kind, RiskLevel risk) {
            if (kind == Kind.RELEASE_SIGNOFF || kind == Kind.CLARIFICATION || risk == RiskLevel.CRITICAL) {
                return true;
            }
            return switch (autonomy) {
                case SUPERVISED -> true;
                case GUARDED -> kind == Kind.PROTECTED_CHANGE || risk.atLeast(RiskLevel.HIGH);
                case AUTONOMOUS -> false;
            };
        }
    }
}
