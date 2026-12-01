package com.example.sdlc.engine;

import com.example.sdlc.governance.Approvals;
import com.example.sdlc.governance.PolicyEngine;
import com.example.sdlc.llm.LlmClient;
import com.example.sdlc.model.ArtifactStore;
import com.example.sdlc.model.Decision;
import com.example.sdlc.model.Enums.RiskLevel;
import com.example.sdlc.model.Enums.RunStatus;
import com.example.sdlc.model.Enums.StageStatus;
import com.example.sdlc.model.Scenario;
import com.example.sdlc.observability.AuditLog;
import com.example.sdlc.observability.MetricsCollector;
import com.example.sdlc.workspace.Workspace;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Everything a run knows: the shared, stateful context preserved across stages and checkpoints. */
public final class RunContext {

    final String runId;
    final Scenario scenario;
    final RunOptions options;
    final Path runDir;
    final WorkflowGraph graph;
    final Map<String, StageRecord> records = new ConcurrentHashMap<>();
    final ArtifactStore artifacts = new ArtifactStore();
    final List<Decision> decisions = new ArrayList<>();
    final Map<String, String> feedback = new ConcurrentHashMap<>();
    final Map<String, Approvals.Request> pendingApprovals = new ConcurrentHashMap<>();
    final List<String> amendments = new ArrayList<>();
    final AuditLog audit;
    final MetricsCollector metrics = new MetricsCollector();
    final Workspace workspace;
    final Approvals.Gateway gateway;
    final Approvals.Policy approvalPolicy;
    final PolicyEngine policy;
    final Chaos chaos;
    final LlmClient llm;
    final Instant startedAt = Instant.now();
    final AtomicInteger decisionSeq = new AtomicInteger();
    final AtomicInteger approvalSeq = new AtomicInteger();
    final Map<String, Integer> remediationCycles = new ConcurrentHashMap<>();
    volatile RunStatus status = RunStatus.RUNNING;
    volatile String stopReason;
    volatile boolean pauseRequested;

    RunContext(String runId, Scenario scenario, RunOptions options, Path runDir, WorkflowGraph graph,
               AuditLog audit, Workspace workspace, Approvals.Gateway gateway, PolicyEngine policy, LlmClient llm) {
        this.runId = runId;
        this.scenario = scenario;
        this.options = options;
        this.runDir = runDir;
        this.graph = graph;
        this.audit = audit;
        this.workspace = workspace;
        this.gateway = gateway;
        this.approvalPolicy = new Approvals.Policy(options.autonomy());
        this.policy = policy;
        this.chaos = new Chaos(scenario.chaos());
        this.llm = llm;
    }

    // ------------------------------------------------------------------ accessors

    public String runId() { return runId; }
    public Scenario scenario() { return scenario; }
    public RunOptions options() { return options; }
    public Path runDir() { return runDir; }
    public WorkflowGraph graph() { return graph; }
    public ArtifactStore artifacts() { return artifacts; }
    public AuditLog audit() { return audit; }
    public MetricsCollector metrics() { return metrics; }
    public Workspace workspace() { return workspace; }
    public PolicyEngine policy() { return policy; }
    public Chaos chaos() { return chaos; }
    public LlmClient llm() { return llm; }
    public RunStatus status() { return status; }
    public String stopReason() { return stopReason; }

    public synchronized List<String> amendments() {
        return List.copyOf(amendments);
    }

    public StageRecord record(String stage) {
        return records.computeIfAbsent(stage, k -> new StageRecord());
    }

    public void setStageStatus(String stage, StageStatus status) {
        record(stage).status = status;
    }

    public Map<String, String> stageStatuses() {
        Map<String, String> m = new LinkedHashMap<>();
        for (StageSpec s : graph.all()) m.put(s.id(), record(s.id()).status.name());
        return m;
    }

    public List<Approvals.Request> pendingApprovals() {
        return List.copyOf(pendingApprovals.values());
    }

    public synchronized List<Decision> decisions() {
        return List.copyOf(decisions);
    }

    public synchronized Decision addDecision(Decision d) {
        Decision withId = d.withId("DEC-" + decisionSeq.incrementAndGet());
        decisions.add(withId);
        audit.record("DECISION", d.stage(), d.actor(), withId.id() + " " + d.type() + ": " + d.summary(),
                Map.of("rationale", String.valueOf(d.rationale()), "inputs", d.inputs()));
        return withId;
    }

    /** Operator kill switch: stop scheduling, finish in-flight work, checkpoint (resumable). */
    public void requestPause(String reason) {
        pauseRequested = true;
        stopReason = reason;
    }

    // ------------------------------------------------------------------ human checkpoints

    /**
     * Single entry point for every human checkpoint. Applies the autonomy policy first: when a human
     * is not required, the auto-approval itself is audited so autonomy is always traceable.
     */
    public Approvals.Decision requestApproval(String stage, Approvals.Kind kind, RiskLevel risk, String summary,
                                              Map<String, Object> details) throws InterruptedException {
        if (!approvalPolicy.requiresHuman(kind, risk)) {
            audit.record("AUTO_APPROVED", stage, "orchestrator",
                    kind + " auto-approved: risk " + risk + " is within autonomy level " + options.autonomy(),
                    Map.of("summary", summary));
            return Approvals.Decision.approve("orchestrator", "within autonomy boundary", "AUTO_POLICY");
        }
        String id = "APR-" + approvalSeq.incrementAndGet();
        Approvals.Request req = new Approvals.Request(id, runId, stage, kind, risk, summary, details);
        StageStatus before = record(stage).status;
        record(stage).status = StageStatus.AWAITING_APPROVAL;
        pendingApprovals.put(id, req);
        audit.record("APPROVAL_REQUESTED", stage, "orchestrator", id + " " + kind + " (risk " + risk + "): " + summary,
                Map.of("approvalId", id, "kind", kind.name(), "risk", risk.name()));
        Instant t0 = Instant.now();
        Approvals.Decision d;
        try {
            d = gateway.request(req);
        } finally {
            pendingApprovals.remove(id);
            record(stage).status = before == StageStatus.AWAITING_APPROVAL ? StageStatus.RUNNING : before;
        }
        metrics.approval(d.approved(), Duration.between(t0, Instant.now()));
        audit.record(d.approved() ? "APPROVAL_GRANTED" : "APPROVAL_REJECTED", stage, d.approver() + " via " + d.channel(),
                id + " " + kind + (d.comment() == null || d.comment().isBlank() ? "" : ": \"" + d.comment() + "\""),
                d.toJson());
        addDecision(Decision.of(stage, kind == Approvals.Kind.CLARIFICATION ? "CLARIFICATION" : "APPROVAL",
                (d.approved() ? "Approved " : "Rejected ") + kind + " " + id
                        + (d.answers().isEmpty() ? "" : " answers=" + d.answers()),
                d.comment(), d.approver() + " (" + d.channel() + ")", List.of()));
        return d;
    }
}
