package com.example.sdlc.api;

import com.example.sdlc.governance.Approvals;
import com.example.sdlc.model.Artifact;
import com.example.sdlc.observability.AuditLog;
import com.example.sdlc.observability.ReliabilityReport;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Human oversight & control plane. Agents execute; humans start runs, answer clarifications,
 * approve/reject checkpoints, pause runs and inspect evidence.
 */
@RestController
@RequestMapping("/api/v1")
public class RunController {

    public record DecisionRequest(Boolean approved, String approver, String comment, Map<String, String> answers) {
    }

    private final RunRegistry registry;

    public RunController(RunRegistry registry) {
        this.registry = registry;
    }

    @GetMapping("/scenarios")
    public Mono<List<String>> scenarios() {
        return Mono.fromCallable(registry::scenarioNames).subscribeOn(Schedulers.boundedElastic());
    }

    @PostMapping("/runs")
    public Mono<ResponseEntity<Map<String, Object>>> start(@RequestBody RunRegistry.StartRequest req) {
        return registry.start(req).map(h -> {
            String id = h.ctx().runId();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("runId", id);
            body.put("status", h.ctx().status().name());
            body.put("links", Map.of(
                    "self", "/api/v1/runs/" + id,
                    "approvals", "/api/v1/runs/" + id + "/approvals",
                    "events", "/api/v1/runs/" + id + "/events",
                    "summary", "/api/v1/runs/" + id + "/summary"));
            return ResponseEntity.accepted().location(URI.create("/api/v1/runs/" + id)).body(body);
        });
    }

    @GetMapping("/runs")
    public List<Map<String, Object>> list() {
        return registry.list();
    }

    @GetMapping("/runs/{runId}")
    public Map<String, Object> get(@PathVariable String runId) {
        return registry.status(registry.get(runId));
    }

    @GetMapping("/runs/{runId}/approvals")
    public List<Map<String, Object>> pending(@PathVariable String runId) {
        return registry.get(runId).ctx().pendingApprovals().stream().map(Approvals.Request::toJson).toList();
    }

    @PostMapping("/runs/{runId}/approvals/{approvalId}")
    public Map<String, Object> decide(@PathVariable String runId, @PathVariable String approvalId,
                                      @RequestBody DecisionRequest req) {
        if (req.approved() == null && (req.answers() == null || req.answers().isEmpty())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "'approved' (true/false) or 'answers' is required");
        }
        String approver = req.approver() == null || req.approver().isBlank() ? "anonymous-reviewer" : req.approver();
        boolean approved = req.approved() == null || req.approved();
        Approvals.Decision d = new Approvals.Decision(approved, approver, req.comment() == null ? "" : req.comment(),
                req.answers() == null ? Map.of() : req.answers(), "API");
        registry.decide(runId, approvalId, d);
        return Map.of("runId", runId, "approvalId", approvalId, "approved", approved, "approver", approver);
    }

    /** Operator kill switch: stops scheduling new stages; in-flight stages finish; the run is resumable. */
    @PostMapping("/runs/{runId}/pause")
    public Map<String, Object> pause(@PathVariable String runId) {
        registry.get(runId).ctx().requestPause("Paused by operator via API");
        return Map.of("runId", runId, "pauseRequested", true);
    }

    /** Live, replayable audit stream (Server-Sent Events). */
    @GetMapping(value = "/runs/{runId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<Map<String, Object>>> events(@PathVariable String runId) {
        return registry.events(runId).map(e -> ServerSentEvent.<Map<String, Object>>builder(e)
                .id(String.valueOf(e.get("seq")))
                .event(String.valueOf(e.get("type")))
                .build());
    }

    @GetMapping("/runs/{runId}/artifacts/{key}")
    public Map<String, Object> artifact(@PathVariable String runId, @PathVariable String key) {
        Artifact a = registry.get(runId).ctx().artifacts().latest(key)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No artifact " + key));
        return a.toJson();
    }

    @GetMapping(value = "/runs/{runId}/summary", produces = "text/markdown")
    public Mono<String> summary(@PathVariable String runId) {
        return file(runId, "SUMMARY.md", "INCIDENT.md");
    }

    @GetMapping(value = "/runs/{runId}/diff", produces = MediaType.TEXT_PLAIN_VALUE)
    public Mono<String> diff(@PathVariable String runId) {
        return Mono.fromCallable(() -> registry.get(runId).ctx().workspace().diffAgainstOriginal())
                .subscribeOn(Schedulers.boundedElastic());
    }

    @GetMapping(value = "/runs/{runId}/graph", produces = MediaType.TEXT_PLAIN_VALUE)
    public String graph(@PathVariable String runId) {
        var ctx = registry.get(runId).ctx();
        return ctx.graph().toMermaid(ctx.stageStatuses());
    }

    @GetMapping("/runs/{runId}/audit/verify")
    public Mono<Map<String, Object>> verify(@PathVariable String runId) {
        return Mono.fromCallable(() -> {
            Path f = registry.get(runId).ctx().audit().file();
            String problem = AuditLog.verify(f);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("intact", problem == null);
            m.put("problem", problem);
            m.put("events", registry.get(runId).ctx().audit().events().size());
            return m;
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @GetMapping("/reliability")
    public Mono<Map<String, Object>> reliability() {
        return Mono.fromCallable(() -> ReliabilityReport.compute(registry.runsDir())).subscribeOn(Schedulers.boundedElastic());
    }

    private Mono<String> file(String runId, String... candidates) {
        return Mono.fromCallable(() -> {
            Path dir = registry.get(runId).ctx().runDir();
            for (String c : candidates) {
                if (Files.exists(dir.resolve(c))) return Files.readString(dir.resolve(c), StandardCharsets.UTF_8);
            }
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Not available yet (run still in progress?)");
        }).subscribeOn(Schedulers.boundedElastic());
    }
}
