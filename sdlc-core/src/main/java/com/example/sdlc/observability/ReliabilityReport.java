package com.example.sdlc.observability;

import com.example.sdlc.util.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Aggregates per-run metrics (metrics-history.jsonl) into fleet-level reliability indicators. */
public final class ReliabilityReport {

    private ReliabilityReport() {
    }

    public static Map<String, Object> compute(Path runsDir) throws IOException {
        Path hist = runsDir.resolve("metrics-history.jsonl");
        List<Map<String, Object>> runs = new ArrayList<>();
        if (Files.exists(hist)) {
            for (String l : Files.readAllLines(hist, StandardCharsets.UTF_8)) if (!l.isBlank()) runs.add(Json.parseObject(l));
        }
        int completed = 0, retries = 0, rollbacks = 0, fallbacks = 0, remediations = 0, replans = 0, execs = 0;
        long mttrSum = 0, mttrN = 0;
        List<Long> latencies = new ArrayList<>();
        List<Object> rows = new ArrayList<>();
        for (Map<String, Object> r : runs) {
            Map<String, Object> m = Json.map(r.get("metrics"));
            if ("COMPLETED".equals(r.get("status"))) completed++;
            retries += num(m.get("retries"));
            rollbacks += num(m.get("rollbacks"));
            fallbacks += num(m.get("fallbacks"));
            remediations += num(m.get("remediationCycles"));
            replans += num(m.get("replans"));
            execs += num(m.get("stageExecutions"));
            if (m.get("mttrMs") != null) {
                int n = Math.max(1, num(m.get("incidentsRecovered")));
                mttrSum += (long) num(m.get("mttrMs")) * n;
                mttrN += n;
            }
            latencies.add((long) num(m.get("agentLatencyMs")));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("runId", r.get("runId"));
            row.put("type", r.get("type"));
            row.put("status", r.get("status"));
            row.put("retries", num(m.get("retries")));
            row.put("fallbacks", num(m.get("fallbacks")));
            row.put("remediationCycles", num(m.get("remediationCycles")));
            row.put("rollbacks", num(m.get("rollbacks")));
            row.put("mttrMs", m.get("mttrMs"));
            row.put("agentLatencyMs", num(m.get("agentLatencyMs")));
            rows.add(row);
        }
        latencies.sort(Long::compare);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("runs", runs.size());
        out.put("runSuccessRate", runs.isEmpty() ? null : round((double) completed / runs.size()));
        out.put("stageExecutions", execs);
        out.put("retryFrequency", execs == 0 ? null : round((double) retries / execs));
        out.put("fallbacks", fallbacks);
        out.put("remediationCycles", remediations);
        out.put("replans", replans);
        out.put("rollbackFrequency", runs.isEmpty() ? null : round((double) rollbacks / runs.size()));
        out.put("mttrMs", mttrN == 0 ? null : mttrSum / mttrN);
        out.put("agentLatencyP50Ms", MetricsCollector.percentile(latencies, 50));
        out.put("agentLatencyP95Ms", MetricsCollector.percentile(latencies, 95));
        out.put("perRun", rows);
        return out;
    }

    public static String markdown(Map<String, Object> r) {
        StringBuilder sb = new StringBuilder("# Reliability report\n\n| Metric | Value |\n|---|---|\n");
        sb.append("| Runs | ").append(r.get("runs")).append(" |\n");
        sb.append("| Run success rate (failure drills fail by design) | ").append(r.get("runSuccessRate")).append(" |\n");
        sb.append("| Stage executions | ").append(r.get("stageExecutions")).append(" |\n");
        sb.append("| Retry frequency (retries / stage execution) | ").append(r.get("retryFrequency")).append(" |\n");
        sb.append("| Fallback activations | ").append(r.get("fallbacks")).append(" |\n");
        sb.append("| Remediation cycles | ").append(r.get("remediationCycles")).append(" |\n");
        sb.append("| Re-plans (lineage invalidations + review loops) | ").append(r.get("replans")).append(" |\n");
        sb.append("| Rollback frequency (rollbacks / run) | ").append(r.get("rollbackFrequency")).append(" |\n");
        sb.append("| MTTR (failure detected -> recovered) | ").append(r.get("mttrMs") == null ? "n/a" : r.get("mttrMs") + " ms").append(" |\n");
        sb.append("| Agent latency p50 / p95 (excl. human wait) | ").append(r.get("agentLatencyP50Ms")).append(" / ")
                .append(r.get("agentLatencyP95Ms")).append(" ms |\n\n");
        sb.append("| Run | Type | Status | Retries | Fallbacks | Remediations | Rollbacks | MTTR ms | Agent latency ms |\n");
        sb.append("|---|---|---|---|---|---|---|---|---|\n");
        for (Object o : Json.list(r.get("perRun"))) {
            Map<String, Object> x = Json.map(o);
            sb.append("| ").append(x.get("runId")).append(" | ").append(x.get("type")).append(" | ").append(x.get("status"))
                    .append(" | ").append(x.get("retries")).append(" | ").append(x.get("fallbacks")).append(" | ")
                    .append(x.get("remediationCycles")).append(" | ").append(x.get("rollbacks")).append(" | ")
                    .append(x.get("mttrMs") == null ? "-" : x.get("mttrMs")).append(" | ").append(x.get("agentLatencyMs")).append(" |\n");
        }
        return sb.toString();
    }

    private static int num(Object o) {
        return o == null ? 0 : ((Number) o).intValue();
    }

    private static double round(double d) {
        return Math.round(d * 1000) / 1000.0;
    }
}
