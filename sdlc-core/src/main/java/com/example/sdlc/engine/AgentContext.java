package com.example.sdlc.engine;

import com.example.sdlc.engine.Exceptions.ApprovalRejectedException;
import com.example.sdlc.engine.Exceptions.PermanentAgentException;
import com.example.sdlc.engine.Exceptions.SafeStopException;
import com.example.sdlc.governance.Approvals;
import com.example.sdlc.governance.PolicyEngine;
import com.example.sdlc.llm.LlmClient;
import com.example.sdlc.model.Artifact;
import com.example.sdlc.model.Enums.RiskLevel;
import com.example.sdlc.model.Scenario;
import com.example.sdlc.workspace.FileChange;
import com.example.sdlc.workspace.UnifiedDiff;
import com.example.sdlc.workspace.Workspace;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The agent's sandboxed view of the run. Every read is recorded (lineage), every write goes through
 * policy guardrails and, when required, a human checkpoint before it reaches the workspace.
 */
public final class AgentContext {

    private final RunContext run;
    private final StageSpec stage;
    private final int attempt;
    private final String feedback;
    private final Map<String, Integer> consumed = new LinkedHashMap<>();

    AgentContext(RunContext run, StageSpec stage, int attempt, String feedback) {
        this.run = run;
        this.stage = stage;
        this.attempt = attempt;
        this.feedback = feedback;
    }

    public String stageId() { return stage.id(); }
    public int attempt() { return attempt; }
    public String runId() { return run.runId(); }
    public Scenario scenario() { return run.scenario(); }
    public Workspace workspace() { return run.workspace(); }
    public LlmClient llm() { return run.llm(); }
    public RunContext run() { return run; }

    /** Feedback from a failed gate, a reviewer rejection or a failed validation (null when none). */
    public String feedback() { return feedback; }

    @SuppressWarnings("unchecked")
    public Map<String, Object> input(String key) {
        Artifact a = run.artifacts().require(key);
        consumed.put(key, a.version());
        return (Map<String, Object>) a.data();
    }

    public Optional<Map<String, Object>> optionalInput(String key) {
        return run.artifacts().has(key) ? Optional.of(input(key)) : Optional.empty();
    }

    Map<String, Integer> consumed() {
        return consumed;
    }

    public List<String> consumedRefs() {
        List<String> refs = new ArrayList<>();
        consumed.forEach((k, v) -> refs.add(k + "@v" + v));
        return refs;
    }

    public void note(String message) {
        run.audit().record("AGENT_NOTE", stage.id(), stage.agent().name(), message);
    }

    public boolean chaos(String kind) {
        boolean fired = run.chaos().fire(kind, stage.id());
        if (fired) run.audit().record("CHAOS_INJECTED", stage.id(), "chaos", kind);
        return fired;
    }

    public Approvals.Decision askHuman(Approvals.Kind kind, RiskLevel risk, String summary, Map<String, Object> details)
            throws InterruptedException {
        return run.requestApproval(stage.id(), kind, risk, summary, details);
    }

    /**
     * Guarded write path: policy check, then human approval if required, then a journaled apply.
     * Returns the policy verdict for reporting.
     */
    public PolicyEngine.Verdict applyChanges(List<FileChange> changes, String purpose) throws InterruptedException {
        PolicyEngine.Verdict v = run.policy().evaluate(changes);
        List<Object> findings = new ArrayList<>();
        v.findings().forEach(f -> findings.add(f.toJson()));
        run.audit().record("POLICY_EVALUATED", stage.id(), "policy-engine",
                purpose + ": " + changes.size() + " change(s), verdict " + v.action(), Map.of("findings", findings));

        switch (v.action()) {
            case SAFE_STOP -> {
                run.metrics().policyViolation();
                run.audit().record("POLICY_VIOLATION", stage.id(), "policy-engine",
                        "CRITICAL guardrail breach, initiating safe-stop", Map.of("findings", findings));
                throw new SafeStopException("Policy breach in " + stage.id() + ": "
                        + v.findings().stream().filter(f -> f.action() == PolicyEngine.Action.SAFE_STOP)
                        .map(f -> f.rule() + " " + f.path()).distinct().toList());
            }
            case BLOCK -> {
                run.metrics().policyViolation();
                throw new PermanentAgentException("Policy blocked change set: " + v.findings().stream()
                        .filter(f -> f.action() == PolicyEngine.Action.BLOCK)
                        .map(f -> f.rule() + " " + f.path() + " (" + f.message() + ")").toList());
            }
            case REQUIRE_APPROVAL -> {
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("findings", findings);
                details.put("preview", preview(changes));
                Approvals.Decision d = askHuman(Approvals.Kind.PROTECTED_CHANGE, v.maxRisk(),
                        purpose + " touches protected paths: " + v.findings().stream()
                                .filter(f -> f.action() == PolicyEngine.Action.REQUIRE_APPROVAL)
                                .map(PolicyEngine.Finding::path).distinct().toList(), details);
                if (!d.approved()) {
                    throw new ApprovalRejectedException("Protected change rejected by " + d.approver(), d.comment());
                }
            }
            default -> {
                // ALLOW
            }
        }
        // Dry-run everything first so a change set is applied all-or-nothing.
        for (FileChange c : changes) {
            String problem = run.workspace().dryRun(c);
            if (problem != null && c.op() != FileChange.Op.APPEND) {
                // APPEND targets may be created by an earlier change in the same set; re-checked at apply time
                boolean createdEarlier = changes.stream().anyMatch(o -> o != c && o.op() == FileChange.Op.CREATE
                        && o.path().equals(c.path()) && changes.indexOf(o) < changes.indexOf(c));
                if (!createdEarlier) {
                    throw new com.example.sdlc.workspace.Workspace.ChangeConflictException(problem);
                }
            }
        }
        for (FileChange c : changes) {
            run.workspace().apply(stage.id(), c);
            run.audit().record("FILE_CHANGED", stage.id(), stage.agent().name(), c.op() + " " + c.path());
        }
        return v;
    }

    private String preview(List<FileChange> changes) {
        StringBuilder sb = new StringBuilder();
        for (FileChange c : changes) {
            if (c.op() == FileChange.Op.CREATE) {
                sb.append(UnifiedDiff.diff(c.path(), null, c.text()));
            } else {
                sb.append("~ ").append(c.op()).append(' ').append(c.path()).append('\n');
                if (c.text() != null) {
                    for (String l : c.text().split("\n")) sb.append("+ ").append(l).append('\n');
                }
            }
        }
        String s = sb.toString();
        return s.length() > 3000 ? s.substring(0, 3000) + "\n... (truncated)" : s;
    }
}
