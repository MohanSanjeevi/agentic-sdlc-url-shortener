package com.example.sdlc.engine;

import com.example.sdlc.agents.Agent;
import com.example.sdlc.engine.Exceptions.PermanentAgentException;
import com.example.sdlc.engine.Exceptions.SafeStopException;
import com.example.sdlc.engine.Exceptions.TransientAgentException;
import com.example.sdlc.engine.StageSpec.RemediationPolicy;
import com.example.sdlc.engine.StageSpec.RetryPolicy;
import com.example.sdlc.governance.PolicyEngine;
import com.example.sdlc.governance.ScriptedApprovalGateway;
import com.example.sdlc.llm.LlmClient;
import com.example.sdlc.model.Enums.RunStatus;
import com.example.sdlc.model.Enums.ScenarioType;
import com.example.sdlc.model.Enums.StageStatus;
import com.example.sdlc.model.Scenario;
import com.example.sdlc.observability.AuditLog;
import com.example.sdlc.workspace.BuildRunner;
import com.example.sdlc.workspace.FileChange;
import com.example.sdlc.workspace.Workspace;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Engine semantics with tiny fake agents: parallelism, joins, retry, fallback, remediation, safe-stop, lineage. */
class OrchestratorTest {

    /** Agent built from a lambda. */
    record Fake(String name, Fn fn) implements Agent {
        interface Fn {
            Output run(AgentContext ctx) throws Exception;
        }

        @Override
        public Output run(AgentContext ctx) throws Exception {
            return fn.run(ctx);
        }
    }

    private static RunContext context(WorkflowGraph g) throws Exception {
        Path tmp = Files.createTempDirectory("sdlc-test");
        Path repo = Files.createDirectories(tmp.resolve("repo/src"));
        Files.writeString(repo.resolve("App.java"), "class App {}\n");
        Scenario sc = new Scenario("t", ScenarioType.BROWNFIELD, "test", "req", List.of(), Map.of(), List.of(), List.of());
        RunOptions opt = RunOptions.defaults(tmp.resolve("repo"), tmp.resolve("runs")).withBuild(BuildRunner.Mode.PARSE).withEcho(false);
        Path runDir = Files.createDirectories(tmp.resolve("runs/r1"));
        return new RunContext("r1", sc, opt, runDir, g, new AuditLog(runDir.resolve("audit.jsonl"), "r1", false),
                Workspace.createFrom(opt.targetRepo(), runDir.resolve("ws")),
                new ScriptedApprovalGateway(List.of(), Map.of(), "test"), new PolicyEngine(), LlmClient.NONE);
    }

    private static Agent.Output out(String key, Object v) {
        return new Agent.Output().artifact(key, Map.of("v", v));
    }

    @Test
    void parallelBranchesJoinBeforeDependentStage() throws Exception {
        Map<String, Long> started = new ConcurrentHashMap<>();
        Map<String, Long> ended = new ConcurrentHashMap<>();
        Fake.Fn slow = ctx -> {
            started.put(ctx.stageId(), System.nanoTime());
            Thread.sleep(150);
            ended.put(ctx.stageId(), System.nanoTime());
            return out(ctx.stageId(), 1);
        };
        WorkflowGraph g = new WorkflowGraph()
                .add(StageSpec.stage("a", "X", new Fake("a", slow)))
                .add(StageSpec.stage("b", "X", new Fake("b", slow)))
                .add(StageSpec.stage("join", "X", new Fake("j", ctx -> {
                    started.put("join", System.nanoTime());
                    return out("join", 1);
                })).dependsOn("a", "b"));
        RunContext ctx = context(g);
        assertEquals(RunStatus.COMPLETED, new Orchestrator(ctx).run());
        assertTrue(started.get("b") < ended.get("a"), "a and b overlap (parallel)");
        assertTrue(started.get("join") > Math.max(ended.get("a"), ended.get("b")), "join waits for both");
    }

    @Test
    void transientFailureIsRetriedThenSucceeds() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        WorkflowGraph g = new WorkflowGraph().add(StageSpec.stage("s", "X", new Fake("s", ctx -> {
            if (calls.incrementAndGet() < 3) throw new TransientAgentException("flaky");
            return out("s", 1);
        })).retry(new RetryPolicy(3, java.time.Duration.ofMillis(1), 1.0)));
        RunContext ctx = context(g);
        assertEquals(RunStatus.COMPLETED, new Orchestrator(ctx).run());
        assertEquals(3, calls.get());
        assertEquals(2, ((Number) ctx.metrics().snapshot().get("retries")).intValue());
        assertTrue(ctx.metrics().snapshot().get("mttrMs") != null, "recovery measured");
    }

    @Test
    void permanentFailureUsesFallbackWithoutRetrying() throws Exception {
        AtomicInteger primary = new AtomicInteger();
        WorkflowGraph g = new WorkflowGraph().add(StageSpec.stage("s", "X", new Fake("p", ctx -> {
            primary.incrementAndGet();
            throw new PermanentAgentException("deterministic failure");
        })).fallback(new Fake("fb", ctx -> out("s", "fallback"))));
        RunContext ctx = context(g);
        assertEquals(RunStatus.COMPLETED, new Orchestrator(ctx).run());
        assertEquals(1, primary.get());
        assertEquals(1, ((Number) ctx.metrics().snapshot().get("fallbacks")).intValue());
    }

    @Test
    void failureWithoutRemediationRollsBackWorkspace() throws Exception {
        WorkflowGraph g = new WorkflowGraph()
                .add(StageSpec.stage("write", "X", new Fake("w", ctx -> {
                    ctx.applyChanges(List.of(FileChange.create("src/New.java", "class New {}\n")), "test");
                    return out("write", 1);
                })))
                .add(StageSpec.stage("boom", "X", new Fake("b", ctx -> {
                    throw new PermanentAgentException("nope");
                })).dependsOn("write"));
        RunContext ctx = context(g);
        assertEquals(RunStatus.FAILED_ROLLED_BACK, new Orchestrator(ctx).run());
        assertTrue(ctx.workspace().changedFiles().isEmpty(), "workspace restored to baseline");
        assertEquals(StageStatus.ROLLED_BACK, ctx.record("write").status());
    }

    @Test
    void remediationBackEdgeIsBounded() throws Exception {
        AtomicInteger impl = new AtomicInteger();
        AtomicInteger check = new AtomicInteger();
        WorkflowGraph g = new WorkflowGraph()
                .add(StageSpec.stage("impl:1", "X", new Fake("i", ctx -> out("code", impl.incrementAndGet()))))
                .add(StageSpec.stage("validate", "X", new Fake("v", ctx -> {
                    ctx.input("code");
                    check.incrementAndGet();
                    throw new PermanentAgentException("still broken");
                })).dependsOn("impl:1").retry(RetryPolicy.of(1)).remediation(new RemediationPolicy(List.of("impl:"), 2)));
        RunContext ctx = context(g);
        assertEquals(RunStatus.FAILED_ROLLED_BACK, new Orchestrator(ctx).run());
        assertEquals(3, impl.get(), "1 initial + 2 remediation cycles");
        assertEquals(3, check.get());
    }

    @Test
    void remediationRecoversWhenFixed() throws Exception {
        AtomicInteger impl = new AtomicInteger();
        WorkflowGraph g = new WorkflowGraph()
                .add(StageSpec.stage("impl:1", "X", new Fake("i", ctx -> out("code", impl.incrementAndGet()))))
                .add(StageSpec.stage("validate", "X", new Fake("v", ctx -> {
                    int v = ((Number) ctx.input("code").get("v")).intValue();
                    if (v < 2) throw new PermanentAgentException("broken build");
                    return out("report", "ok");
                })).dependsOn("impl:1").retry(RetryPolicy.of(1)).remediation(new RemediationPolicy(List.of("impl:"), 2)));
        RunContext ctx = context(g);
        assertEquals(RunStatus.COMPLETED, new Orchestrator(ctx).run());
        assertEquals(1, ((Number) ctx.metrics().snapshot().get("remediationCycles")).intValue());
    }

    @Test
    void safeStopHaltsAndRollsBack() throws Exception {
        WorkflowGraph g = new WorkflowGraph()
                .add(StageSpec.stage("w", "X", new Fake("w", ctx -> {
                    ctx.applyChanges(List.of(FileChange.create("src/A.java", "class A {}\n")), "t");
                    return out("w", 1);
                })))
                .add(StageSpec.stage("bad", "X", new Fake("b", ctx -> {
                    throw new SafeStopException("guardrail");
                })).dependsOn("w"))
                .add(StageSpec.stage("never", "X", new Fake("n", ctx -> out("n", 1))).dependsOn("bad"));
        RunContext ctx = context(g);
        assertEquals(RunStatus.SAFE_STOPPED, new Orchestrator(ctx).run());
        assertEquals(StageStatus.PENDING, ctx.record("never").status());
        assertTrue(ctx.workspace().changedFiles().isEmpty());
        assertEquals(null, AuditLog.verify(ctx.audit().file()));
    }

    @Test
    void lineageInvalidatesOnlyConsumersOfChangedArtifact() throws Exception {
        AtomicInteger producer = new AtomicInteger();
        AtomicInteger consumer = new AtomicInteger();
        AtomicInteger bystander = new AtomicInteger();
        WorkflowGraph g = new WorkflowGraph()
                .add(StageSpec.stage("src", "X", new Fake("p", ctx -> out("data", producer.incrementAndGet()))))
                .add(StageSpec.stage("other", "X", new Fake("o", ctx -> out("other", bystander.incrementAndGet()))))
                .add(StageSpec.stage("use", "X", new Fake("c", ctx -> {
                    ctx.input("data");
                    return out("used", consumer.incrementAndGet());
                })).dependsOn("src"))
                .add(StageSpec.stage("end", "X", new Fake("e", ctx -> out("end", 1))).dependsOn("use", "other"));
        RunContext ctx = context(g);
        Orchestrator o = new Orchestrator(ctx).onStageSucceeded((id, c) -> {
            if (id.equals("use") && producer.get() == 1) c.setStageStatus("src", StageStatus.INVALIDATED); // upstream change
        });
        assertEquals(RunStatus.COMPLETED, o.run());
        assertEquals(2, producer.get());
        assertEquals(2, consumer.get(), "consumer re-ran because data v1 -> v2");
        assertEquals(1, bystander.get(), "independent stage not re-run");
        assertEquals(2, ctx.artifacts().require("data").version());
    }

    @Test
    void cyclesAreRejected() {
        WorkflowGraph g = new WorkflowGraph()
                .add(StageSpec.stage("a", "X", null).dependsOn("b"))
                .add(StageSpec.stage("b", "X", null).dependsOn("a"));
        try {
            g.topologicalOrder();
            throw new AssertionError("expected cycle detection");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage().contains("cycle"));
        }
    }

    @Test
    void executionBudgetStopsRunawayLoops() throws Exception {
        WorkflowGraph g = new WorkflowGraph()
                .add(StageSpec.stage("impl:1", "X", new Fake("i", ctx -> out("code", System.nanoTime()))))
                .add(StageSpec.stage("validate", "X", new Fake("v", ctx -> {
                    ctx.input("code");
                    throw new PermanentAgentException("never passes");
                })).dependsOn("impl:1").retry(RetryPolicy.of(1)).remediation(new RemediationPolicy(List.of("impl:"), 100)));
        RunContext base = context(g);
        RunOptions small = new RunOptions(base.options().targetRepo(), base.options().runsDir(), base.options().autonomy(),
                BuildRunner.Mode.PARSE, 2, 10, java.time.Duration.ofMinutes(1), null, false);
        RunContext ctx = new RunContext("r2", base.scenario(), small, base.runDir(), g,
                new AuditLog(base.runDir().resolve("audit2.jsonl"), "r2", false), base.workspace(),
                new ScriptedApprovalGateway(List.of(), Map.of(), "t"), new PolicyEngine(), LlmClient.NONE);
        assertEquals(RunStatus.SAFE_STOPPED, new Orchestrator(ctx).run());
        assertTrue(ctx.stopReason().contains("budget"));
        assertFalse(ctx.workspace().changedFiles().iterator().hasNext());
    }
}
