package com.example.sdlc.agents;

import com.example.sdlc.engine.AgentContext;
import com.example.sdlc.model.Decision;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A unit of autonomous work. Agents read inputs and produce artifacts/decisions through
 * {@link AgentContext}; they never decide control flow, gates, approvals or retries. That is the
 * orchestrator's job (agents execute inside defined autonomy boundaries).
 */
public interface Agent {

    String name();

    Output run(AgentContext ctx) throws Exception;

    final class Output {
        private final Map<String, Object> artifacts = new LinkedHashMap<>();
        private final List<Decision> decisions = new ArrayList<>();

        public Output artifact(String key, Object data) {
            artifacts.put(key, data);
            return this;
        }

        public Output decision(Decision d) {
            decisions.add(d);
            return this;
        }

        public Map<String, Object> artifacts() {
            return artifacts;
        }

        public List<Decision> decisions() {
            return decisions;
        }
    }
}
