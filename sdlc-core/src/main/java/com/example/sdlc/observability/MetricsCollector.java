package com.example.sdlc.observability;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reliability metrics for one run: attempts, success rate, retries, fallbacks, rollbacks,
 * remediation cycles, approval wait, MTTR (failure detected -> recovered) and latency.
 */
public final class MetricsCollector {

    private final Instant started = Instant.now();
    private Instant finished;
    private int stageExecutions;
    private int stageSuccesses;
    private int stageFailures;
    private int retries;
    private int fallbacks;
    private int rollbacks;
    private int remediationCycles;
    private int replans;
    private int approvalsRequested;
    private int approvalsRejected;
    private int policyViolations;
    private long humanWaitMillis;
    private final Map<String, List<Long>> stageLatencies = new LinkedHashMap<>();
    /** open failure episodes keyed by "recovery key" (stage or remediation scope). */
    private final Map<String, Instant> openIncidents = new ConcurrentHashMap<>();
    private final List<Long> recoveryMillis = new ArrayList<>();
    private int unrecoveredIncidents;

    public synchronized void stageExecuted(String stage, Duration d, boolean success) {
        stageExecutions++;
        if (success) stageSuccesses++;
        else stageFailures++;
        stageLatencies.computeIfAbsent(baseName(stage), k -> new ArrayList<>()).add(d.toMillis());
    }

    public synchronized void retry() { retries++; }
    public synchronized void fallback() { fallbacks++; }
    public synchronized void rollback() { rollbacks++; }
    public synchronized void remediation() { remediationCycles++; }
    public synchronized void replan() { replans++; }
    public synchronized void policyViolation() { policyViolations++; }

    public synchronized void approval(boolean approved, Duration waited) {
        approvalsRequested++;
        if (!approved) approvalsRejected++;
        humanWaitMillis += waited.toMillis();
    }

    /** A failure was detected; starts an MTTR clock if one is not already running for this key. */
    public void incidentOpened(String key) {
        openIncidents.putIfAbsent(key, Instant.now());
    }

    /** The failure identified by key has been recovered (stage eventually succeeded). */
    public synchronized void incidentResolved(String key) {
        Instant t = openIncidents.remove(key);
        if (t != null) recoveryMillis.add(Duration.between(t, Instant.now()).toMillis());
    }

    public synchronized void finish() {
        finished = Instant.now();
        unrecoveredIncidents = openIncidents.size();
    }

    public synchronized Map<String, Object> snapshot() {
        Map<String, Object> m = new LinkedHashMap<>();
        long e2e = Duration.between(started, finished == null ? Instant.now() : finished).toMillis();
        m.put("endToEndLatencyMs", e2e);
        m.put("humanWaitMs", humanWaitMillis);
        m.put("agentLatencyMs", Math.max(0, e2e - humanWaitMillis));
        m.put("stageExecutions", stageExecutions);
        m.put("stageSuccesses", stageSuccesses);
        m.put("stageFailures", stageFailures);
        m.put("stageSuccessRate", stageExecutions == 0 ? 1.0 : round((double) stageSuccesses / stageExecutions));
        m.put("retries", retries);
        m.put("retryRate", stageExecutions == 0 ? 0.0 : round((double) retries / stageExecutions));
        m.put("fallbacks", fallbacks);
        m.put("rollbacks", rollbacks);
        m.put("remediationCycles", remediationCycles);
        m.put("replans", replans);
        m.put("approvalsRequested", approvalsRequested);
        m.put("approvalsRejected", approvalsRejected);
        m.put("policyViolations", policyViolations);
        m.put("incidentsRecovered", recoveryMillis.size());
        m.put("incidentsUnrecovered", unrecoveredIncidents);
        m.put("mttrMs", recoveryMillis.isEmpty() ? null
                : recoveryMillis.stream().mapToLong(Long::longValue).sum() / recoveryMillis.size());
        Map<String, Object> lat = new LinkedHashMap<>();
        stageLatencies.forEach((k, v) -> lat.put(k, Map.of(
                "count", v.size(),
                "p50Ms", percentile(v, 50),
                "p95Ms", percentile(v, 95))));
        m.put("stageLatency", lat);
        return m;
    }

    private static String baseName(String stage) {
        int i = stage.indexOf(':');
        return i > 0 ? stage.substring(0, i) : stage;
    }

    public static long percentile(List<Long> values, int p) {
        if (values.isEmpty()) return 0;
        List<Long> s = new ArrayList<>(values);
        s.sort(Long::compare);
        int idx = (int) Math.ceil(p / 100.0 * s.size()) - 1;
        return s.get(Math.max(0, Math.min(idx, s.size() - 1)));
    }

    private static double round(double d) {
        return Math.round(d * 1000) / 1000.0;
    }
}
