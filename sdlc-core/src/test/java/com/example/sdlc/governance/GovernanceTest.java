package com.example.sdlc.governance;

import com.example.sdlc.model.Enums.Autonomy;
import com.example.sdlc.model.Enums.RiskLevel;
import com.example.sdlc.observability.AuditLog;
import com.example.sdlc.workspace.FileChange;
import com.example.sdlc.workspace.Workspace;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Guardrails: policy engine, autonomy policy, tamper-evident audit, workspace safety. */
class GovernanceTest {

    private final PolicyEngine policy = new PolicyEngine();

    @Test
    void hardCodedSecretTriggersSafeStop() {
        var v = policy.evaluate(List.of(FileChange.create("src/main/java/A.java",
                "class A { String apiKey = \"sk-live-abcdefghijklmnopqrstuvwxyz\"; }")));
        assertEquals(PolicyEngine.Action.SAFE_STOP, v.action());
    }

    @Test
    void pathTraversalTriggersSafeStop() {
        assertEquals(PolicyEngine.Action.SAFE_STOP, policy.evaluate(List.of(FileChange.create("../etc/passwd", "x"))).action());
        assertEquals(PolicyEngine.Action.SAFE_STOP, policy.evaluate(List.of(FileChange.create(".github/x/../../../y", "x"))).action());
    }

    @Test
    void schemaAndConfigChangesRequireApproval() {
        assertEquals(PolicyEngine.Action.REQUIRE_APPROVAL,
                policy.evaluate(List.of(FileChange.append("src/main/resources/schema.sql", "CREATE TABLE t(id INT);"))).action());
        assertEquals(PolicyEngine.Action.REQUIRE_APPROVAL,
                policy.evaluate(List.of(FileChange.replace("src/main/resources/application.yml", "a", "b"))).action());
        var drop = policy.evaluate(List.of(FileChange.append("src/main/resources/schema.sql", "DROP TABLE short_url;")));
        assertEquals(RiskLevel.CRITICAL, drop.maxRisk());
    }

    @Test
    void disablingTestsAndLoggingIpsAreBlocked() {
        assertEquals(PolicyEngine.Action.BLOCK, policy.evaluate(List.of(FileChange.create("src/test/java/T.java",
                "@Disabled class T {}"))).action());
        assertEquals(PolicyEngine.Action.BLOCK, policy.evaluate(List.of(FileChange.create("src/main/java/L.java",
                "log.info(\"client {}\", ClientInfo.clientIp(req));"))).action());
    }

    @Test
    void ordinaryCodeIsAllowed() {
        assertTrue(policy.evaluate(List.of(FileChange.create("src/main/java/Ok.java", "class Ok { int x = 1; }")))
                .allowedWithoutHuman());
    }

    @Test
    void autonomyPolicyMatrix() {
        var guarded = new Approvals.Policy(Autonomy.GUARDED);
        var autonomous = new Approvals.Policy(Autonomy.AUTONOMOUS);
        var supervised = new Approvals.Policy(Autonomy.SUPERVISED);
        assertFalse(guarded.requiresHuman(Approvals.Kind.OUTPUT_REVIEW, RiskLevel.MEDIUM));
        assertTrue(guarded.requiresHuman(Approvals.Kind.OUTPUT_REVIEW, RiskLevel.HIGH));
        assertTrue(guarded.requiresHuman(Approvals.Kind.PROTECTED_CHANGE, RiskLevel.MEDIUM));
        assertFalse(autonomous.requiresHuman(Approvals.Kind.PROTECTED_CHANGE, RiskLevel.HIGH));
        assertTrue(autonomous.requiresHuman(Approvals.Kind.RELEASE_SIGNOFF, RiskLevel.LOW), "release always human");
        assertTrue(autonomous.requiresHuman(Approvals.Kind.OUTPUT_REVIEW, RiskLevel.CRITICAL), "critical always human");
        assertTrue(supervised.requiresHuman(Approvals.Kind.OUTPUT_REVIEW, RiskLevel.LOW));
    }

    @Test
    void auditChainDetectsTampering() throws Exception {
        Path f = Files.createTempDirectory("audit").resolve("audit.jsonl");
        AuditLog log = new AuditLog(f, "r", false);
        log.record("A", "s", "x", "first");
        log.record("B", "s", "x", "second");
        log.record("C", "s", "x", "third");
        assertNull(AuditLog.verify(f));
        List<String> lines = Files.readAllLines(f);
        lines.set(1, lines.get(1).replace("second", "edited"));
        Files.write(f, lines);
        String problem = AuditLog.verify(f);
        assertNotNull(problem);
        assertTrue(problem.contains("seq 2"));
    }

    @Test
    void workspaceAnchorsUndoAndRollback() throws Exception {
        Path tmp = Files.createTempDirectory("ws");
        Path repo = Files.createDirectories(tmp.resolve("repo/src"));
        Files.writeString(repo.resolve("A.java"), "class A {\n  int x;\n  int x2;\n}\n");
        Workspace ws = Workspace.createFrom(tmp.resolve("repo"), tmp.resolve("sandbox"));

        ws.apply("s1", FileChange.insertAfter("src/A.java", "  int x2;\n", "  int y;\n"));
        assertTrue(ws.read("src/A.java").contains("int y;"));
        assertThrows(Workspace.ChangeConflictException.class,
                () -> ws.apply("s1", FileChange.replace("src/A.java", "int x", "long x")), "ambiguous anchor rejected");
        assertThrows(Workspace.ChangeConflictException.class,
                () -> ws.apply("s1", FileChange.replace("src/A.java", "missing", "z")), "missing anchor rejected");
        assertThrows(SecurityException.class, () -> ws.apply("s1", FileChange.create("../escape.txt", "x")));

        ws.apply("s2", FileChange.create("src/B.java", "class B {}\n"));
        assertEquals(1, ws.undoStage("s2"));
        assertFalse(ws.exists("src/B.java"));
        assertEquals(List.of("src/A.java"), ws.changedFiles());
        ws.rollbackAll();
        assertTrue(ws.changedFiles().isEmpty());
        assertEquals(Files.readString(repo.resolve("A.java")), ws.read("src/A.java"), "original untouched");
    }
}
