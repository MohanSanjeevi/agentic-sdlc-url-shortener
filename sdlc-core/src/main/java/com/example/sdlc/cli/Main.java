package com.example.sdlc.cli;

import com.example.sdlc.engine.Orchestrator;
import com.example.sdlc.engine.RunOptions;
import com.example.sdlc.engine.Runs;
import com.example.sdlc.governance.Approvals;
import com.example.sdlc.governance.ConsoleApprovalGateway;
import com.example.sdlc.governance.ScriptedApprovalGateway;
import com.example.sdlc.llm.AnthropicLlmClient;
import com.example.sdlc.llm.LlmClient;
import com.example.sdlc.model.Enums.Autonomy;
import com.example.sdlc.model.Enums.RunStatus;
import com.example.sdlc.model.Scenario;
import com.example.sdlc.observability.AuditLog;
import com.example.sdlc.util.Json;
import com.example.sdlc.workspace.BuildRunner;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Command line entry point.
 * <pre>
 *   run --scenario scenarios/greenfield.json [--target target-app/url-shortener] [--runs .sdlc/runs]
 *       [--interactive] [--autonomy SUPERVISED|GUARDED|AUTONOMOUS] [--build parse|maven|auto]
 *       [--chaos transient:impl,break-build:impl:MC-T3] [--halt-after architecture] [--quiet]
 *   resume  &lt;runDir&gt; [--interactive]
 *   verify-audit &lt;runDir&gt;
 *   report  [--runs .sdlc/runs]
 * </pre>
 */
public final class Main {

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            usage();
            System.exit(2);
        }
        Map<String, String> opts = parse(Arrays.copyOfRange(args, 1, args.length));
        int code = switch (args[0]) {
            case "run" -> run(opts);
            case "resume" -> resume(opts);
            case "verify-audit" -> verify(opts);
            case "report" -> report(opts);
            default -> {
                usage();
                yield 2;
            }
        };
        System.exit(code);
    }

    private static int run(Map<String, String> o) throws Exception {
        Scenario sc = Scenario.load(Path.of(require(o, "scenario")));
        if (o.containsKey("chaos")) sc = sc.withChaos(List.of(o.get("chaos").split(",")));
        RunOptions opt = RunOptions.defaults(Path.of(o.getOrDefault("target", "target-app/url-shortener")).toAbsolutePath(),
                        Path.of(o.getOrDefault("runs", ".sdlc/runs")).toAbsolutePath())
                .withAutonomy(Autonomy.valueOf(o.getOrDefault("autonomy", "GUARDED").toUpperCase()))
                .withBuild(BuildRunner.Mode.valueOf(o.getOrDefault("build", "auto").toUpperCase()))
                .withHaltAfter(o.get("halt-after"))
                .withEcho(!o.containsKey("quiet"));
        Files.createDirectories(opt.runsDir());
        LlmClient llm = AnthropicLlmClient.fromEnv();
        Approvals.Gateway gw = gateway(o, sc);
        banner(sc, opt, llm, gw);
        Orchestrator orch = Runs.start(sc, opt, gw, llm);
        RunStatus st = orch.run();
        return finish(orch, st);
    }

    private static int resume(Map<String, String> o) throws Exception {
        Path runDir = Path.of(require(o, "_0"));
        Scenario sc = Scenario.fromJson(Json.map(Json.parseObject(Files.readString(runDir.resolve("state.json"))).get("scenario")));
        Orchestrator orch = Runs.resume(runDir, gateway(o, sc), AnthropicLlmClient.fromEnv(), !o.containsKey("quiet"));
        System.out.println("Resuming " + runDir);
        return finish(orch, orch.run());
    }

    private static int verify(Map<String, String> o) throws Exception {
        Path file = Path.of(require(o, "_0")).resolve("audit.jsonl");
        String problem = AuditLog.verify(file);
        long n = Files.readAllLines(file).stream().filter(l -> !l.isBlank()).count();
        System.out.println(problem == null ? "Audit chain INTACT (" + n + " events): " + file : "Audit chain BROKEN: " + problem);
        return problem == null ? 0 : 1;
    }

    /** Aggregated reliability metrics across all runs (success rate, retries, rollbacks, MTTR, latency). */
    private static int report(Map<String, String> o) throws Exception {
        Path runs = Path.of(o.getOrDefault("runs", ".sdlc/runs"));
        String md = com.example.sdlc.observability.ReliabilityReport.markdown(
                com.example.sdlc.observability.ReliabilityReport.compute(runs));
        Files.createDirectories(runs);
        Files.writeString(runs.resolve("RELIABILITY.md"), md, StandardCharsets.UTF_8);
        System.out.println(md);
        System.out.println("Written to " + runs.resolve("RELIABILITY.md"));
        return 0;
    }

    private static Approvals.Gateway gateway(Map<String, String> o, Scenario sc) {
        if (o.containsKey("interactive")) return new ConsoleApprovalGateway(System.getProperty("user.name", "reviewer"));
        return new ScriptedApprovalGateway(sc.scriptedApprovals(), sc.scriptedClarifications(), "demo-reviewer (scripted)");
    }

    private static int finish(Orchestrator orch, RunStatus st) {
        var ctx = orch.context();
        System.out.println();
        System.out.println("============================================================");
        System.out.println(" Run " + ctx.runId() + " finished: " + st + (ctx.stopReason() == null ? "" : " (" + ctx.stopReason() + ")"));
        System.out.println(" Evidence: " + ctx.runDir());
        System.out.println("   SUMMARY.md, audit.jsonl, lineage.md, graph.mmd, metrics.json, changes.diff, artifacts/, workspace/");
        System.out.println(" Metrics : " + Json.write(ctx.metrics().snapshot()));
        System.out.println("============================================================");
        return st == RunStatus.COMPLETED || st == RunStatus.PAUSED ? 0 : 1;
    }

    private static void banner(Scenario sc, RunOptions opt, LlmClient llm, Approvals.Gateway gw) {
        System.out.println("============================================================");
        System.out.println(" Agentic SDLC orchestrator");
        System.out.println(" Scenario : " + sc.type() + " - " + sc.title());
        System.out.println(" Target   : " + opt.targetRepo());
        System.out.println(" Autonomy : " + opt.autonomy() + "   Build: " + opt.buildMode() + "   LLM: " + llm.describe());
        System.out.println(" Humans   : " + (gw instanceof ConsoleApprovalGateway ? "interactive console" : "scripted (demo, labelled SCRIPTED in audit)"));
        if (!sc.chaos().isEmpty()) System.out.println(" Chaos    : " + sc.chaos());
        System.out.println("============================================================");
    }

    private static Map<String, String> parse(String[] a) {
        Map<String, String> m = new LinkedHashMap<>();
        int pos = 0;
        for (int i = 0; i < a.length; i++) {
            if (a[i].startsWith("--")) {
                String k = a[i].substring(2);
                if (i + 1 < a.length && !a[i + 1].startsWith("--")) m.put(k, a[++i]);
                else m.put(k, "true");
            } else {
                m.put("_" + pos++, a[i]);
            }
        }
        return m;
    }

    private static String require(Map<String, String> o, String k) {
        String v = o.get(k);
        if (v == null) throw new IllegalArgumentException("Missing argument: " + (k.startsWith("_") ? "<path>" : "--" + k));
        return v;
    }

    private static void usage() {
        System.out.println("""
                Usage:
                  run --scenario <file.json> [--target <repo>] [--runs <dir>] [--interactive]
                      [--autonomy SUPERVISED|GUARDED|AUTONOMOUS] [--build parse|maven|auto]
                      [--chaos kind[:stage],...] [--halt-after <stage>] [--quiet]
                  resume <runDir> [--interactive]
                  verify-audit <runDir>
                  report [--runs <dir>]""");
    }
}
