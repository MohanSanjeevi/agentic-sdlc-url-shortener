package com.example.sdlc;

import com.example.sdlc.engine.Orchestrator;
import com.example.sdlc.engine.RunContext;
import com.example.sdlc.engine.RunOptions;
import com.example.sdlc.engine.Runs;
import com.example.sdlc.governance.ScriptedApprovalGateway;
import com.example.sdlc.llm.LlmClient;
import com.example.sdlc.model.Enums.RunStatus;
import com.example.sdlc.model.Scenario;
import com.example.sdlc.observability.AuditLog;
import com.example.sdlc.playbook.Playbook;
import com.example.sdlc.util.Json;
import com.example.sdlc.workspace.BuildRunner;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Runs the real scenarios against the real target application (build mode PARSE, scripted humans). */
class ScenarioEndToEndTest {

    private static Path root() {
        Path p = Path.of("").toAbsolutePath();
        return Files.exists(p.resolve("scenarios")) ? p : p.getParent();
    }

    private static RunContext run(String scenario, RunStatus expected) throws Exception {
        Scenario sc = Scenario.load(root().resolve("scenarios/" + scenario + ".json"));
        RunOptions opt = RunOptions.defaults(root().resolve("target-app/url-shortener"),
                Files.createTempDirectory("sdlc-e2e")).withBuild(BuildRunner.Mode.PARSE).withEcho(false);
        Orchestrator o = Runs.start(sc, opt, new ScriptedApprovalGateway(sc.scriptedApprovals(), sc.scriptedClarifications(),
                "test"), LlmClient.NONE);
        assertEquals(expected, o.run(), scenario + " status");
        RunContext ctx = o.context();
        assertNull(AuditLog.verify(ctx.audit().file()), "audit chain intact");
        return ctx;
    }

    private static long events(RunContext ctx, String type) {
        return ctx.audit().events().stream().filter(e -> type.equals(e.get("type"))).count();
    }

    @Test
    void greenfieldCompletesWithDesignRejectionLoop() throws Exception {
        RunContext ctx = run("greenfield", RunStatus.COMPLETED);
        assertEquals(2, ctx.artifacts().require("design").version(), "design re-planned after rejection");
        assertEquals(true, Json.map(ctx.artifacts().data("design").get("params")).get("ssrfGuard"));
        assertTrue(ctx.workspace().read("src/main/java/com/example/urlshortener/linkhealth/LinkHealthChecker.java")
                .contains("isPrivateOrLocalHost"));
        assertTrue(Files.exists(ctx.runDir().resolve("SUMMARY.md")));
    }

    @Test
    void brownfieldRecoversFromTransientFaultAndBrokenBuild() throws Exception {
        RunContext ctx = run("brownfield", RunStatus.COMPLETED);
        Map<String, Object> m = ctx.metrics().snapshot();
        assertEquals(1, ((Number) m.get("retries")).intValue());
        assertEquals(1, ((Number) m.get("remediationCycles")).intValue());
        assertTrue(m.get("mttrMs") != null);
        assertTrue(ctx.workspace().read("src/main/java/com/example/urlshortener/service/UrlService.java")
                .contains("isClickLimitReached"));
    }

    @Test
    void ambiguousRequirementIsClarifiedAndReplannedAfterAmendment() throws Exception {
        RunContext ctx = run("ambiguous", RunStatus.COMPLETED);
        assertEquals(List.of("SSRF_GUARD", "TRUSTED_PROXY", "NEGATIVE_CACHE"),
                Json.strings(ctx.artifacts().data("requirements").get("intents")));
        assertEquals(2, ctx.artifacts().require("requirements").version());
        assertEquals(1, ctx.artifacts().require("codebase-index").version(), "independent branch not re-run");
        assertTrue(ctx.graph().get("impl:SG-T1") != null, "graph re-expanded with the new task");
        assertTrue(events(ctx, "REPLAN") >= 3);
    }

    @Test
    void drillsRollBackAndSafeStopCleanly() throws Exception {
        RunContext rb = run("drill-rollback", RunStatus.FAILED_ROLLED_BACK);
        assertTrue(rb.workspace().changedFiles().isEmpty());
        assertEquals(1L, events(rb, "FALLBACK"));
        RunContext ss = run("drill-safestop", RunStatus.SAFE_STOPPED);
        assertTrue(ss.workspace().changedFiles().isEmpty());
        assertTrue(Files.exists(ss.runDir().resolve("INCIDENT.md")));
    }

    @Test
    void pausedRunResumesFromCheckpoint() throws Exception {
        Scenario sc = Scenario.load(root().resolve("scenarios/greenfield.json"));
        RunOptions opt = RunOptions.defaults(root().resolve("target-app/url-shortener"), Files.createTempDirectory("sdlc-resume"))
                .withBuild(BuildRunner.Mode.PARSE).withEcho(false).withHaltAfter("planning");
        Orchestrator first = Runs.start(sc, opt, new ScriptedApprovalGateway(sc.scriptedApprovals(), Map.of(), "t"), LlmClient.NONE);
        assertEquals(RunStatus.PAUSED, first.run());
        Orchestrator second = Runs.resume(first.context().runDir(),
                new ScriptedApprovalGateway(sc.scriptedApprovals(), Map.of(), "t"), LlmClient.NONE, false);
        assertEquals(RunStatus.COMPLETED, second.run());
        assertNull(AuditLog.verify(first.context().audit().file()));
    }

    @Test
    void playbookDetectsIntentsAndAmbiguity() {
        assertEquals(List.of("MAX_CLICKS"), Playbook.detectIntents("Add a click limit (maxClicks) per link"));
        assertEquals(3, Playbook.clarificationsFor("Make it more secure and faster for enterprise").size());
        assertTrue(Playbook.clarificationsFor("Add a click limit per link").isEmpty());
        assertEquals(List.of("a", "b"), Playbook.parse("a, b; note").options());
    }

    @Test
    void jsonRoundTrip() {
        Map<String, Object> m = Map.of("s", "q\"\n\\", "n", 42, "l", List.of(1, true, Map.of()));
        assertEquals(Json.write(Json.parse(Json.write(m))), Json.write(Json.parse(Json.write(Json.parse(Json.write(m))))));
        assertEquals("q\"\n\\", Json.parseObject(Json.write(m)).get("s"));
    }
}
