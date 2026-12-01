package com.example.sdlc.api;

import com.example.sdlc.engine.Orchestrator;
import com.example.sdlc.engine.RunContext;
import com.example.sdlc.engine.RunOptions;
import com.example.sdlc.engine.Runs;
import com.example.sdlc.governance.Approvals;
import com.example.sdlc.governance.ScriptedApprovalGateway;
import com.example.sdlc.llm.AnthropicLlmClient;
import com.example.sdlc.model.Enums.Autonomy;
import com.example.sdlc.model.Enums.RunStatus;
import com.example.sdlc.model.Enums.ScenarioType;
import com.example.sdlc.model.Scenario;
import com.example.sdlc.workspace.BuildRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Schedulers;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Owns live runs: starts them off the event loop, bridges human approvals and streams audit events. */
@Service
public class RunRegistry {

    private static final Logger log = LoggerFactory.getLogger(RunRegistry.class);

    /** A run being executed (or finished) in this process. */
    public record Handle(Orchestrator orchestrator, ApiApprovalGateway apiGateway,
                        Sinks.Many<Map<String, Object>> events) {
        public RunContext ctx() {
            return orchestrator.context();
        }
    }

    public record StartRequest(String scenario, String requirement, String type, String title, String approvals,
                               String autonomy, String build, List<String> chaos) {
    }

    private final Map<String, Handle> runs = new ConcurrentHashMap<>();
    private final Path targetRepo;
    private final Path runsDir;
    private final Path scenariosDir;
    private final Duration approvalTimeout;

    public RunRegistry(@Value("${sdlc.target-repo}") String targetRepo,
                       @Value("${sdlc.runs-dir}") String runsDir,
                       @Value("${sdlc.scenarios-dir}") String scenariosDir,
                       @Value("${sdlc.approval-timeout:30m}") Duration approvalTimeout) {
        this.targetRepo = Path.of(targetRepo).toAbsolutePath().normalize();
        this.runsDir = Path.of(runsDir).toAbsolutePath().normalize();
        this.scenariosDir = Path.of(scenariosDir).toAbsolutePath().normalize();
        this.approvalTimeout = approvalTimeout;
    }

    public Mono<Handle> start(StartRequest req) {
        return Mono.fromCallable(() -> {
            Scenario sc = scenario(req);
            if (req.chaos() != null && !req.chaos().isEmpty()) sc = sc.withChaos(req.chaos());
            RunOptions opt = RunOptions.defaults(targetRepo, runsDir)
                    .withAutonomy(Autonomy.valueOf(orDefault(req.autonomy(), "GUARDED").toUpperCase()))
                    .withBuild(BuildRunner.Mode.valueOf(orDefault(req.build(), "AUTO").toUpperCase()))
                    .withEcho(false);
            Files.createDirectories(runsDir);
            boolean scripted = "scripted".equalsIgnoreCase(req.approvals());
            ApiApprovalGateway api = new ApiApprovalGateway(approvalTimeout);
            Approvals.Gateway gw = scripted
                    ? new ScriptedApprovalGateway(sc.scriptedApprovals(), sc.scriptedClarifications(), "demo-reviewer (scripted)")
                    : api;
            Orchestrator orch = Runs.start(sc, opt, gw, AnthropicLlmClient.fromEnv());
            Sinks.Many<Map<String, Object>> sink = Sinks.many().replay().all();
            orch.context().audit().events().forEach(sink::tryEmitNext);
            orch.context().audit().onEvent(sink::tryEmitNext); // AuditLog.record is synchronized: serialized emits
            Handle h = new Handle(orch, api, sink);
            runs.put(orch.context().runId(), h);
            Mono.fromCallable(orch::run)
                    .subscribeOn(Schedulers.boundedElastic())
                    .doOnError(e -> log.error("Run {} crashed", orch.context().runId(), e))
                    .doFinally(s -> sink.tryEmitComplete())
                    .subscribe(st -> log.info("Run {} finished: {}", orch.context().runId(), st));
            return h;
        }).subscribeOn(Schedulers.boundedElastic());
    }

    public Handle get(String runId) {
        Handle h = runs.get(runId);
        if (h == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown run " + runId);
        return h;
    }

    public List<Map<String, Object>> list() {
        List<Map<String, Object>> out = new ArrayList<>();
        runs.forEach((id, h) -> out.add(Map.of("runId", id, "status", h.ctx().status().name(),
                "scenario", h.ctx().scenario().title(), "pendingApprovals", h.ctx().pendingApprovals().size())));
        return out;
    }

    public void decide(String runId, String approvalId, Approvals.Decision decision) {
        Handle h = get(runId);
        if (!h.apiGateway().decide(approvalId, decision)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Approval " + approvalId + " is not pending (already decided, timed out, or run uses scripted approvals)");
        }
    }

    public Flux<Map<String, Object>> events(String runId) {
        return get(runId).events().asFlux();
    }

    public Path runsDir() {
        return runsDir;
    }

    public List<String> scenarioNames() throws IOException {
        try (var s = Files.list(scenariosDir)) {
            return s.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".json"))
                    .map(n -> n.substring(0, n.length() - 5)).sorted().toList();
        }
    }

    public Map<String, Object> status(Handle h) {
        RunContext c = h.ctx();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("runId", c.runId());
        m.put("status", c.status().name());
        m.put("stopReason", c.stopReason());
        m.put("scenario", c.scenario().toJson());
        m.put("stages", c.stageStatuses());
        List<Object> pending = new ArrayList<>();
        c.pendingApprovals().forEach(r -> pending.add(r.toJson()));
        m.put("pendingApprovals", pending);
        m.put("artifacts", c.artifacts().latestAll().stream().map(a -> a.ref()).toList());
        m.put("metrics", c.metrics().snapshot());
        m.put("runDir", c.runDir().toString());
        m.put("finished", c.status() != RunStatus.RUNNING);
        return m;
    }

    private Scenario scenario(StartRequest req) throws IOException {
        if (req.scenario() != null && !req.scenario().isBlank()) {
            Path p = scenariosDir.resolve(req.scenario() + ".json").normalize();
            if (!p.startsWith(scenariosDir) || !Files.exists(p)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown scenario '" + req.scenario() + "'");
            }
            return Scenario.load(p);
        }
        if (req.requirement() == null || req.requirement().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Provide either 'scenario' or 'requirement'");
        }
        return new Scenario("adhoc", ScenarioType.valueOf(orDefault(req.type(), "BROWNFIELD").toUpperCase()),
                orDefault(req.title(), "Ad-hoc requirement"), req.requirement(), List.of(), Map.of(), List.of(), List.of());
    }

    private static String orDefault(String v, String d) {
        return v == null || v.isBlank() ? d : v;
    }
}
