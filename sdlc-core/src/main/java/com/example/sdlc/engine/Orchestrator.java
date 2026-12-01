package com.example.sdlc.engine;

import com.example.sdlc.agents.Agent;
import com.example.sdlc.engine.Exceptions.ApprovalRejectedException;
import com.example.sdlc.engine.Exceptions.PermanentAgentException;
import com.example.sdlc.engine.Exceptions.SafeStopException;
import com.example.sdlc.governance.Approvals;
import com.example.sdlc.model.Artifact;
import com.example.sdlc.model.Decision;
import com.example.sdlc.model.Enums.RiskLevel;
import com.example.sdlc.model.Enums.RunStatus;
import com.example.sdlc.model.Enums.StageStatus;
import com.example.sdlc.util.Json;
import com.example.sdlc.workspace.Workspace;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/**
 * Stateful, non-linear SDLC orchestrator.
 *
 * <p>Scheduling: any stage whose ancestors have all succeeded is started (parallel paths); a stage
 * with several dependencies is a synchronisation barrier (join). After each completion the
 * orchestrator re-evaluates lineage (re-plan), dynamic expansion, remediation back-edges, scenario
 * events, budgets and the kill switch, and checkpoints state to disk so a run can be resumed.</p>
 */
public final class Orchestrator {

    private record Outcome(String stage, boolean success, boolean safeStop, boolean rejected, String error) {
    }

    private final RunContext ctx;
    /** Hooks invoked after a stage succeeds (e.g. dynamic graph expansion after planning). */
    private final List<BiConsumer<String, RunContext>> successHooks = new ArrayList<>();
    private final Set<String> firedEvents = new HashSet<>();
    /** Compensation is deferred until every in-flight agent has been interrupted and drained. */
    private String pendingRollback;

    public Orchestrator(RunContext ctx) {
        this.ctx = ctx;
    }

    public Orchestrator onStageSucceeded(BiConsumer<String, RunContext> hook) {
        successHooks.add(hook);
        return this;
    }

    public RunContext context() {
        return ctx;
    }

    // ===================================================================== main loop

    public RunStatus run() throws IOException, InterruptedException {
        ctx.graph.topologicalOrder(); // fail fast on cycles / dangling dependencies
        ctx.audit.record("RUN_STARTED", null, "orchestrator",
                ctx.scenario.type() + " scenario '" + ctx.scenario.title() + "' autonomy=" + ctx.options.autonomy()
                        + " build=" + ctx.options.buildMode(), ctx.options.toJson());
        checkpoint();

        ExecutorService pool = Executors.newFixedThreadPool(ctx.options.parallelism(), r -> {
            Thread t = new Thread(r, "sdlc-agent");
            t.setDaemon(true);
            return t;
        });
        CompletionService<Outcome> cs = new ExecutorCompletionService<>(pool);
        Set<String> inFlight = new LinkedHashSet<>();
        int executionsStarted = 0;
        try {
            while (true) {
                // ---- governance checks before scheduling more work
                if (Files.exists(ctx.runDir.resolve("STOP")) && !ctx.pauseRequested) {
                    ctx.requestPause("Kill switch file STOP detected");
                }
                if (ctx.status != RunStatus.RUNNING) break;
                Duration elapsed = Duration.between(ctx.startedAt, Instant.now());
                if (elapsed.compareTo(ctx.options.maxWallClock()) > 0) {
                    safeStop("Wall-clock budget exceeded (" + ctx.options.maxWallClock() + ")");
                    break;
                }

                if (!ctx.pauseRequested) {
                    for (String id : readyStages(inFlight)) {
                        if (executionsStarted >= ctx.options.maxStageExecutions()) {
                            safeStop("Execution budget exceeded (" + ctx.options.maxStageExecutions()
                                    + " stage executions): possible runaway loop");
                            break;
                        }
                        executionsStarted++;
                        inFlight.add(id);
                        ctx.record(id).status = StageStatus.RUNNING;
                        cs.submit(() -> executeStage(id));
                    }
                    if (ctx.status != RunStatus.RUNNING) break;
                }
                if (inFlight.isEmpty()) break;

                Future<Outcome> f = cs.poll(250, TimeUnit.MILLISECONDS);
                if (f == null) continue;
                Outcome o;
                try {
                    o = f.get();
                } catch (Exception e) {
                    throw new IllegalStateException("Stage execution crashed", e);
                }
                inFlight.remove(o.stage);
                handleOutcome(o);
                checkpoint();
            }
        } finally {
            if (!inFlight.isEmpty()) {
                pool.shutdownNow(); // interrupts agents and pending approvals
                pool.awaitTermination(10, TimeUnit.SECONDS);
            } else {
                pool.shutdown();
            }
            if (!inFlight.isEmpty()) {
                ctx.audit.record("DRAINED", null, "orchestrator", "Interrupted in-flight stages " + inFlight);
            }
        }
        finish();
        return ctx.status;
    }

    private List<String> readyStages(Set<String> inFlight) {
        List<String> ready = new ArrayList<>();
        for (String id : ctx.graph.topologicalOrder()) {
            StageStatus st = ctx.record(id).status;
            if (inFlight.contains(id) || !(st == StageStatus.PENDING || st == StageStatus.INVALIDATED)) continue;
            if (ancestors(id).stream().allMatch(a -> ctx.record(a).status.isTerminalSuccess())) ready.add(id);
        }
        return ready;
    }

    private Set<String> ancestors(String id) {
        Set<String> out = new LinkedHashSet<>();
        List<String> stack = new ArrayList<>(ctx.graph.get(id).dependsOnList());
        while (!stack.isEmpty()) {
            String n = stack.remove(stack.size() - 1);
            if (out.add(n) && ctx.graph.get(n) != null) stack.addAll(ctx.graph.get(n).dependsOnList());
        }
        return out;
    }

    // ===================================================================== stage execution

    private Outcome executeStage(String id) {
        StageSpec s = ctx.graph.get(id);
        StageRecord rec = ctx.record(id);
        rec.executions++;
        rec.startedAt = Instant.now();
        ctx.audit.record("STAGE_STARTED", id, s.agent().name(),
                s.phase + " (execution #" + rec.executions + ")", Map.of("dependsOn", s.dependsOnList()));

        for (Gate g : s.entryGates) {
            Gate.Result r = g.evaluate(ctx);
            ctx.audit.record(r.passed() ? "GATE_PASSED" : "GATE_FAILED", id, "orchestrator",
                    "entry:" + g.name() + " - " + r.message());
            if (!r.passed()) {
                return fail(id, rec, "Entry gate '" + g.name() + "' failed: " + r.message(), false);
            }
        }

        int undone = ctx.workspace.undoStage(id); // idempotent re-execution: compensate previous writes
        if (undone > 0) {
            ctx.audit.record("COMPENSATED", id, "orchestrator", "Reverted " + undone + " file write(s) from previous execution");
        }

        Agent current = s.agent();
        boolean usedFallback = false;
        String feedback = ctx.feedback.get(id);
        int attempt = 0;
        while (true) {
            attempt++;
            Instant t0 = Instant.now();
            AgentContext actx = new AgentContext(ctx, s, attempt, feedback);
            try {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                if (actx.chaos("transient")) {
                    throw new Exceptions.TransientAgentException("Injected transient fault (e.g. tool timeout)");
                }
                Agent.Output out = current.run(actx);

                // Store outputs with lineage
                for (Map.Entry<String, Object> e : out.artifacts().entrySet()) {
                    Artifact a = ctx.artifacts.put(e.getKey(), e.getValue(), id, actx.consumedRefs());
                    ctx.audit.record("ARTIFACT_PRODUCED", id, current.name(), a.ref() + " derivedFrom " + a.derivedFrom(),
                            Map.of("hash", a.hash()));
                }
                for (Decision d : out.decisions()) ctx.addDecision(d);

                // Exit gates (verified by the orchestrator, not self-reported by the agent)
                List<String> gateFailures = new ArrayList<>();
                for (Gate g : s.exitGates) {
                    Gate.Result r = g.evaluate(ctx);
                    ctx.audit.record(r.passed() ? "GATE_PASSED" : "GATE_FAILED", id, "orchestrator",
                            "exit:" + g.name() + " - " + r.message());
                    if (!r.passed()) gateFailures.add(g.name() + ": " + r.message());
                }
                if (!gateFailures.isEmpty()) {
                    throw new GateFailedException(String.join("; ", gateFailures));
                }

                // Human review of the output when the dynamic risk requires it
                RiskLevel risk = s.outputRisk.apply(ctx);
                boolean review = s.reviewKind == Approvals.Kind.RELEASE_SIGNOFF || risk.atLeast(RiskLevel.MEDIUM)
                        || ctx.options.autonomy() == com.example.sdlc.model.Enums.Autonomy.SUPERVISED;
                if (review) {
                    Approvals.Decision d = ctx.requestApproval(id, s.reviewKind, risk,
                            "Review output of " + id + " (" + s.phase + ")", reviewDetails(actx));
                    if (!d.approved()) {
                        rec.reviewCycles++;
                        if (rec.reviewCycles >= s.maxReviewCycles) {
                            throw new ApprovalRejectedException("Rejected " + rec.reviewCycles + " time(s)", d.comment());
                        }
                        feedback = "Reviewer feedback: " + d.comment();
                        ctx.feedback.put(id, feedback);
                        ctx.workspace.undoStage(id);
                        ctx.metrics.replan();
                        ctx.audit.record("REPLAN", id, "orchestrator",
                                "Re-running " + id + " with reviewer feedback (review cycle " + rec.reviewCycles + ")");
                        attempt = 0;
                        continue;
                    }
                }

                ctx.metrics.stageExecuted(id, Duration.between(t0, Instant.now()), true);
                rec.consumed.clear();
                rec.consumed.putAll(actx.consumed());
                rec.produced.clear();
                out.artifacts().keySet().forEach(k -> rec.produced.put(k, ctx.artifacts.require(k).version()));
                rec.agentUsed = current.name();
                rec.lastError = null;
                return new Outcome(id, true, false, false, null);

            } catch (SafeStopException e) {
                ctx.metrics.stageExecuted(id, Duration.between(t0, Instant.now()), false);
                return new Outcome(id, false, true, false, e.getMessage());
            } catch (ApprovalRejectedException e) {
                ctx.metrics.stageExecuted(id, Duration.between(t0, Instant.now()), false);
                ctx.workspace.undoStage(id);
                return new Outcome(id, false, false, true, e.getMessage() + " - " + e.feedback());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                ctx.workspace.undoStage(id);
                return new Outcome(id, false, false, false, "Interrupted");
            } catch (Exception e) {
                ctx.metrics.stageExecuted(id, Duration.between(t0, Instant.now()), false);
                ctx.metrics.incidentOpened(id);
                boolean retriable = !(e instanceof PermanentAgentException)
                        && !(e instanceof Workspace.ChangeConflictException);
                String msg = e.getClass().getSimpleName() + ": " + e.getMessage();
                ctx.audit.record("ATTEMPT_FAILED", id, current.name(), "attempt " + attempt + " - " + msg,
                        Map.of("retriable", retriable));
                int undoneNow = ctx.workspace.undoStage(id);
                if (undoneNow > 0) {
                    ctx.audit.record("COMPENSATED", id, "orchestrator", "Reverted " + undoneNow + " partial write(s)");
                }
                if (e instanceof GateFailedException) feedback = "Exit gate failed: " + e.getMessage();
                if (retriable && attempt < s.retry.maxAttempts()) {
                    Duration backoff = s.retry.backoff(attempt);
                    ctx.metrics.retry();
                    ctx.audit.record("RETRY", id, "orchestrator", "Retry " + (attempt + 1) + "/" + s.retry.maxAttempts()
                            + " after " + backoff.toMillis() + " ms backoff");
                    try {
                        Thread.sleep(backoff.toMillis());
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return new Outcome(id, false, false, false, "Interrupted");
                    }
                    continue;
                }
                if (!usedFallback && s.fallback != null) {
                    usedFallback = true;
                    ctx.metrics.fallback();
                    ctx.audit.record("FALLBACK", id, "orchestrator",
                            "Switching from " + current.name() + " to fallback " + s.fallback.name());
                    current = s.fallback;
                    attempt = 0;
                    continue;
                }
                rec.lastError = msg;
                return new Outcome(id, false, false, false, msg);
            }
        }
    }

    private Map<String, Object> reviewDetails(AgentContext actx) {
        Map<String, Object> d = new LinkedHashMap<>();
        StringBuilder preview = new StringBuilder();
        // show the markdown rendering of what the stage just produced
        for (Artifact a : ctx.artifacts.latestAll()) {
            if (a.producedBy().equals(actx.stageId()) && a.data() instanceof Map<?, ?> m && m.get("markdown") != null) {
                preview.append(m.get("markdown")).append('\n');
            }
        }
        d.put("preview", preview.length() > 4000 ? preview.substring(0, 4000) + "\n..." : preview.toString());
        return d;
    }

    private Outcome fail(String id, StageRecord rec, String msg, boolean safeStop) {
        rec.lastError = msg;
        return new Outcome(id, false, safeStop, false, msg);
    }

    /** Exit-gate failure: retriable (the agent receives the gate message as feedback). */
    static final class GateFailedException extends RuntimeException {
        GateFailedException(String m) {
            super(m);
        }
    }

    // ===================================================================== outcome handling

    private void handleOutcome(Outcome o) throws IOException {
        StageRecord rec = ctx.record(o.stage);
        rec.finishedAt = Instant.now();
        StageSpec spec = ctx.graph.get(o.stage);

        if (o.success) {
            // Stale-input guard: if an input changed while this stage was running, re-run it.
            for (Map.Entry<String, Integer> e : rec.consumed.entrySet()) {
                int latest = ctx.artifacts.require(e.getKey()).version();
                if (latest > e.getValue()) {
                    rec.status = StageStatus.INVALIDATED;
                    ctx.audit.record("INVALIDATED", o.stage, "orchestrator",
                            "Consumed " + e.getKey() + "@v" + e.getValue() + " but v" + latest + " is now current");
                    return;
                }
            }
            rec.status = StageStatus.SUCCEEDED;
            ctx.metrics.incidentResolved(o.stage);
            ctx.metrics.incidentResolved("remediation:" + o.stage);
            ctx.audit.record("STAGE_SUCCEEDED", o.stage, rec.agentUsed, "produced " + rec.produced);
            invalidateConsumersOfChangedOutputs(o.stage);
            for (BiConsumer<String, RunContext> h : successHooks) h.accept(o.stage, ctx);
            fireScenarioEvents(o.stage);
            if (o.stage.equals(ctx.options.haltAfterStage())) {
                ctx.requestPause("Operator halt requested after stage " + o.stage);
                ctx.audit.record("PAUSE_REQUESTED", o.stage, "operator", ctx.stopReason);
            }
            return;
        }

        if (o.safeStop) {
            rec.status = StageStatus.FAILED;
            safeStop(o.error);
            return;
        }

        if (o.rejected) {
            rec.status = StageStatus.FAILED;
            ctx.audit.record("STAGE_REJECTED", o.stage, "human", o.error);
            ctx.addDecision(Decision.of(o.stage, "REJECTION", "Human rejected " + o.stage, o.error, "human", List.of()));
            pendingRollback = "Human rejected " + o.stage;
            ctx.status = RunStatus.REJECTED;
            return;
        }

        if (o.error != null && o.error.equals("Interrupted")) {
            rec.status = StageStatus.PENDING;
            return;
        }

        rec.status = StageStatus.FAILED;
        ctx.audit.record("STAGE_FAILED", o.stage, rec.agentUsed == null ? spec.agent().name() : rec.agentUsed, o.error);

        // Non-linear back-edge: bounded remediation (e.g. validation failed -> re-implement with findings)
        if (spec.remediation != null) {
            int cycles = ctx.remediationCycles.merge(o.stage, 1, Integer::sum);
            if (cycles <= spec.remediation.maxCycles()) {
                ctx.metrics.remediation();
                ctx.metrics.incidentOpened("remediation:" + o.stage);
                Set<String> targets = new LinkedHashSet<>();
                for (StageSpec x : ctx.graph.all()) {
                    for (String prefix : spec.remediation.targets()) {
                        if (x.id().startsWith(prefix) && ctx.record(x.id()).status != StageStatus.SUPERSEDED) {
                            targets.add(x.id());
                        }
                    }
                }
                String findings = Json.str(ctx.artifacts.latest("validation-report")
                        .map(a -> (Object) ((Map<?, ?>) a.data()).get("blockingSummary")).orElse(o.error));
                // Narrow the back-edge to the stages that wrote the files named in the findings (fewer re-runs,
                // no redundant approvals). Falls back to all targets when findings do not name files.
                Set<String> narrowed = new LinkedHashSet<>();
                for (String t : targets) {
                    if (ctx.workspace.filesWrittenBy(t).stream().anyMatch(findings::contains)) narrowed.add(t);
                }
                if (!narrowed.isEmpty()) {
                    targets.retainAll(narrowed);
                }
                Set<String> rerun = new LinkedHashSet<>(targets);
                for (String t : targets) rerun.addAll(ctx.graph.downstreamOf(t));
                rerun.add(o.stage);
                for (String t : rerun) {
                    ctx.record(t).status = StageStatus.INVALIDATED;
                }
                for (String t : targets) ctx.feedback.put(t, "Validation findings to fix: " + findings);
                ctx.audit.record("REMEDIATION", o.stage, "orchestrator",
                        "Cycle " + cycles + "/" + spec.remediation.maxCycles() + ": re-running " + rerun,
                        Map.of("findings", findings));
                ctx.addDecision(Decision.of(o.stage, "REPLAN", "Remediation cycle " + cycles + " for " + targets,
                        findings, "orchestrator", List.of()));
                return;
            }
            ctx.audit.record("REMEDIATION_EXHAUSTED", o.stage, "orchestrator",
                    "No remediation cycles left (" + spec.remediation.maxCycles() + ")");
        }

        pendingRollback = "Stage " + o.stage + " failed: " + o.error;
        ctx.status = RunStatus.FAILED_ROLLED_BACK;
    }

    /** Lineage-driven re-planning: consumers of an older version of a changed artifact are invalidated. */
    private void invalidateConsumersOfChangedOutputs(String producer) {
        Map<String, Integer> produced = ctx.record(producer).produced;
        for (StageSpec s : ctx.graph.all()) {
            if (s.id().equals(producer)) continue;
            StageRecord r = ctx.record(s.id());
            if (r.status != StageStatus.SUCCEEDED) continue;
            for (Map.Entry<String, Integer> p : produced.entrySet()) {
                Integer used = r.consumed.get(p.getKey());
                if (used != null && used < p.getValue()) {
                    r.status = StageStatus.INVALIDATED;
                    ctx.metrics.replan();
                    ctx.audit.record("REPLAN", s.id(), "orchestrator", "Invalidated: input " + p.getKey()
                            + " changed v" + used + " -> v" + p.getValue() + " (produced by " + producer + ")");
                    break;
                }
            }
        }
    }

    private void fireScenarioEvents(String stage) {
        for (Map<String, Object> ev : ctx.scenario.events()) {
            String key = Json.str(ev.get("afterStage")) + "|" + Json.str(ev.get("type"));
            if (!stage.equals(Json.str(ev.get("afterStage"))) || !firedEvents.add(key)) continue;
            if ("AMEND_REQUIREMENT".equals(Json.str(ev.get("type")))) {
                String text = Json.str(ev.get("text"));
                synchronized (ctx) {
                    ctx.amendments.add(text);
                }
                ctx.audit.record("REQUIREMENT_AMENDED", stage, Json.str(ev.getOrDefault("by", "product-owner")), text);
                ctx.addDecision(Decision.of("requirements", "AMENDMENT", "Requirement amended mid-flight", text,
                        Json.str(ev.getOrDefault("by", "product-owner")), List.of()));
                // Only the requirements stage is invalidated here; lineage decides what else must re-run.
                ctx.record("requirements").status = StageStatus.INVALIDATED;
            }
        }
    }

    // ===================================================================== rollback / safe-stop / finish

    private void rollback(String reason) throws IOException {
        String attempted = ctx.workspace.diffAgainstOriginal();
        if (!attempted.isBlank()) {
            Files.writeString(ctx.runDir.resolve("attempted-changes.diff"), attempted, StandardCharsets.UTF_8);
        }
        Set<String> mutated = ctx.workspace.stagesWithWrites();
        int restored = ctx.workspace.rollbackAll();
        for (String s : mutated) {
            if (ctx.graph.get(s) != null) ctx.record(s).status = StageStatus.ROLLED_BACK;
        }
        ctx.metrics.rollback();
        ctx.audit.record("ROLLBACK", null, "orchestrator", "Restored " + restored + " file(s) to baseline. Reason: " + reason,
                Map.of("stagesRolledBack", new ArrayList<>(mutated), "evidence", "attempted-changes.diff"));
        ctx.addDecision(Decision.of("orchestrator", "ROLLBACK", "Workspace rolled back to baseline", reason,
                "orchestrator", List.of()));
    }

    private void safeStop(String reason) throws IOException {
        if (ctx.status != RunStatus.RUNNING) return;
        ctx.audit.record("SAFE_STOP", null, "orchestrator", reason + " (halting scheduling, draining in-flight agents)");
        pendingRollback = "Safe-stop: " + reason;
        ctx.status = RunStatus.SAFE_STOPPED;
        ctx.stopReason = reason;
    }

    private void finish() throws IOException {
        if (pendingRollback != null) {
            rollback(pendingRollback);
        }
        if (ctx.status == RunStatus.RUNNING) {
            if (ctx.pauseRequested) {
                ctx.status = RunStatus.PAUSED;
                ctx.audit.record("RUN_PAUSED", null, "orchestrator", ctx.stopReason + " (resume with: resume "
                        + ctx.runId + ")");
            } else {
                boolean allOk = ctx.graph.all().stream()
                        .allMatch(s -> ctx.record(s.id()).status.isTerminalSuccess()
                                || ctx.record(s.id()).status == StageStatus.SUPERSEDED);
                ctx.status = allOk ? RunStatus.COMPLETED : RunStatus.FAILED_ROLLED_BACK;
                if (!allOk) rollback("Run ended with unfinished stages " + unfinished());
            }
        }
        ctx.metrics.finish();
        if (ctx.status != RunStatus.PAUSED) {
            ctx.audit.record("RUN_FINISHED", null, "orchestrator", "status=" + ctx.status
                    + (ctx.stopReason == null ? "" : " reason=" + ctx.stopReason), ctx.metrics.snapshot());
        }
        RunReports.write(ctx);
        checkpoint();
        if (ctx.status != RunStatus.PAUSED) {
            Map<String, Object> h = new LinkedHashMap<>();
            h.put("runId", ctx.runId);
            h.put("scenario", ctx.scenario.id());
            h.put("type", ctx.scenario.type().name());
            h.put("status", ctx.status.name());
            h.put("finishedAt", Instant.now().toString());
            h.put("metrics", ctx.metrics.snapshot());
            Files.writeString(ctx.options.runsDir().resolve("metrics-history.jsonl"), Json.write(h) + "\n",
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
    }

    private List<String> unfinished() {
        List<String> l = new ArrayList<>();
        for (StageSpec s : ctx.graph.all()) {
            StageStatus st = ctx.record(s.id()).status;
            if (!st.isTerminalSuccess() && st != StageStatus.SUPERSEDED) l.add(s.id() + "=" + st);
        }
        return l;
    }

    public void checkpoint() throws IOException {
        Checkpoints.save(ctx);
    }
}
