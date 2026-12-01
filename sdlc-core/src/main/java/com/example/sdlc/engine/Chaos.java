package com.example.sdlc.engine;

import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic fault injection used to exercise reliability paths (and to measure MTTR).
 * Each entry fires once. Format: {@code kind[:stagePrefix]}
 * <ul>
 *   <li>{@code transient:impl}   - first attempt of a matching stage throws a transient error (retry path)</li>
 *   <li>{@code break-build:impl} - implementation emits a syntax error once (validation, then remediation path)</li>
 *   <li>{@code leak-secret:impl} - implementation tries to write a hard-coded API key (policy, then safe-stop path)</li>
 *   <li>{@code anchor-drift}     - code changes under the agents after analysis (fallback, then rollback path)</li>
 *   <li>{@code llm-down}         - the LLM provider is unavailable (fallback path)</li>
 * </ul>
 */
public final class Chaos {

    private final List<String[]> armed = new ArrayList<>();

    public Chaos(List<String> spec) {
        for (String s : spec) {
            String[] p = s.split(":", 2);
            armed.add(new String[]{p[0].trim(), p.length > 1 ? p[1].trim() : ""});
        }
    }

    /** True exactly once for the first matching (kind, stage) pair. */
    public synchronized boolean fire(String kind, String stageId) {
        for (int i = 0; i < armed.size(); i++) {
            String[] a = armed.get(i);
            if (a[0].equals(kind) && (a[1].isEmpty() || stageId.startsWith(a[1]))) {
                armed.remove(i);
                return true;
            }
        }
        return false;
    }

    public synchronized boolean armed(String kind) {
        return armed.stream().anyMatch(a -> a[0].equals(kind));
    }
}
