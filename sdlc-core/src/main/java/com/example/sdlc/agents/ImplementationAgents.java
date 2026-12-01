package com.example.sdlc.agents;

import com.example.sdlc.engine.AgentContext;
import com.example.sdlc.engine.Exceptions.PermanentAgentException;
import com.example.sdlc.engine.Exceptions.TransientAgentException;
import com.example.sdlc.governance.PolicyEngine;
import com.example.sdlc.llm.LlmClient;
import com.example.sdlc.playbook.Playbook;
import com.example.sdlc.playbook.Recipe;
import com.example.sdlc.util.Json;
import com.example.sdlc.workspace.FileChange;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Implementation agents for one plan task (graph node impl:&lt;taskId&gt;): primary, fallback and LLM variants. */
public final class ImplementationAgents {

    private ImplementationAgents() {
    }

    static String taskId(AgentContext ctx) {
        return ctx.stageId().substring(ctx.stageId().indexOf(':') + 1);
    }

    static Recipe.Task findTask(String taskId) {
        for (Recipe r : Playbook.all()) {
            for (Recipe.Task t : r.tasks()) if (t.id().equals(taskId)) return t;
        }
        throw new PermanentAgentException("Task " + taskId + " not found in playbook");
    }

    static Agent.Output result(AgentContext ctx, String taskId, List<FileChange> changes, PolicyEngine.Verdict v, String how) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("task", taskId);
        m.put("strategy", how);
        m.put("files", changes.stream().map(FileChange::path).distinct().toList());
        m.put("operations", changes.stream().map(c -> c.op() + " " + c.path()).toList());
        m.put("policyVerdict", v.action().name());
        m.put("attempt", ctx.attempt());
        return new Agent.Output().artifact("changes:" + taskId, m);
    }

    /** Fault injection hooks shared by the implementation agents. */
    static List<FileChange> injectFaults(AgentContext ctx, List<FileChange> changes) {
        List<FileChange> out = new ArrayList<>(changes);
        if (ctx.chaos("anchor-drift")) {
            for (FileChange c : out) {
                if (c.anchor() == null) continue;
                Matcher m = Pattern.compile("\\b[a-z]+[A-Z][A-Za-z0-9]*\\b").matcher(c.anchor());
                if (m.find()) {
                    String token = m.group();
                    ctx.workspace().externalEdit(c.path(), token, token + "Renamed");
                    ctx.note("Simulated concurrent refactor by another developer: renamed '" + token + "' in " + c.path());
                    break;
                }
            }
        }
        if (ctx.chaos("break-build")) {
            for (int i = 0; i < out.size(); i++) {
                FileChange c = out.get(i);
                if (c.path().endsWith(".java") && c.text() != null && c.text().contains(";")) {
                    int k = c.text().lastIndexOf(';');
                    out.set(i, new FileChange(c.op(), c.path(), c.anchor(), c.text().substring(0, k) + c.text().substring(k + 1)));
                    ctx.note("Injected defect: removed a ';' in " + c.path());
                    break;
                }
            }
        }
        if (ctx.chaos("leak-secret")) {
            for (int i = 0; i < out.size(); i++) {
                FileChange c = out.get(i);
                if (c.path().endsWith(".java") && c.text() != null) {
                    out.set(i, new FileChange(c.op(), c.path(), c.anchor(),
                            c.text() + "\n    private static final String API_KEY = \"sk-live-4f9a8b7c6d5e4f3a2b1c0d9e8f7a6b5c\";\n"));
                    ctx.note("Injected defect: hard-coded credential in " + c.path());
                    break;
                }
            }
        }
        return out;
    }

    // =====================================================================================================

    /** Primary deterministic implementer: applies the playbook task's anchored edits. */
    public static final class Deterministic implements Agent {
        @Override
        public String name() {
            return "implementation-agent";
        }

        @Override
        public Output run(AgentContext ctx) throws Exception {
            String taskId = taskId(ctx);
            Map<String, Object> plan = ctx.input("plan");
            Map<String, Object> params = Json.map(ctx.input("design").get("params"));
            boolean inPlan = Json.list(plan.get("tasks")).stream().anyMatch(t -> taskId.equals(Json.map(t).get("id")));
            if (!inPlan) throw new PermanentAgentException("Task " + taskId + " is not in the current plan");
            Recipe.Task task = findTask(taskId);
            List<FileChange> changes = injectFaults(ctx, task.changes().apply(params));
            if (ctx.feedback() != null) ctx.note("Re-implementing with feedback: " + ctx.feedback());
            PolicyEngine.Verdict v = ctx.applyChanges(changes, "Task " + taskId + " (" + task.title() + ")");
            return result(ctx, taskId, changes, v, "playbook-exact-anchors");
        }
    }

    /**
     * Fallback: relocates anchors with whitespace-insensitive matching (survives re-formatting by other
     * developers). Still refuses ambiguous or missing matches, so it never guesses.
     */
    public static final class WhitespaceTolerant implements Agent {
        @Override
        public String name() {
            return "implementation-agent-fuzzy-anchor";
        }

        @Override
        public Output run(AgentContext ctx) throws Exception {
            String taskId = taskId(ctx);
            Map<String, Object> params = Json.map(ctx.input("design").get("params"));
            ctx.input("plan");
            Recipe.Task task = findTask(taskId);
            List<FileChange> relocated = new ArrayList<>();
            for (FileChange c : task.changes().apply(params)) {
                if (c.anchor() == null || ctx.workspace().dryRun(c) == null) {
                    relocated.add(c);
                    continue;
                }
                String content = ctx.workspace().read(c.path());
                String regex = anchorRegex(c.anchor());
                Matcher m = Pattern.compile(regex).matcher(content);
                List<String> hits = new ArrayList<>();
                while (m.find()) hits.add(m.group());
                if (hits.size() != 1) {
                    throw new PermanentAgentException("Cannot relocate anchor in " + c.path() + " (" + hits.size()
                            + " whitespace-insensitive matches): the code changed semantically, a human must rebase the change");
                }
                relocated.add(new FileChange(c.op(), c.path(), hits.get(0), c.text()));
                ctx.note("Relocated drifted anchor in " + c.path());
            }
            PolicyEngine.Verdict v = ctx.applyChanges(relocated, "Task " + taskId + " (fallback, relocated anchors)");
            return result(ctx, taskId, relocated, v, "playbook-relocated-anchors");
        }

        static String anchorRegex(String anchor) {
            StringBuilder sb = new StringBuilder();
            for (String tok : anchor.trim().split("\\s+")) {
                if (sb.length() > 0) sb.append("\\s+");
                sb.append(Pattern.quote(tok));
            }
            return sb.toString();
        }
    }

    /**
     * LLM implementer (used as primary when ANTHROPIC_API_KEY is set). Its output is untrusted: it goes
     * through the same policy engine, approvals, syntax and test gates; on any failure the orchestrator
     * falls back to the deterministic playbook.
     */
    public static final class LlmBacked implements Agent {
        @Override
        public String name() {
            return "implementation-agent-llm";
        }

        @Override
        public Output run(AgentContext ctx) throws Exception {
            String taskId = taskId(ctx);
            Map<String, Object> design = ctx.input("design");
            ctx.input("plan");
            Recipe.Task task = findTask(taskId);
            LlmClient llm = ctx.llm();
            if (ctx.chaos("llm-down") || !llm.available()) {
                throw new PermanentAgentException("LLM unavailable: " + llm.describe());
            }
            StringBuilder files = new StringBuilder();
            for (String f : task.files()) {
                if (ctx.workspace().exists(f)) {
                    String c = ctx.workspace().read(f);
                    files.append("\n=== ").append(f).append(" ===\n").append(c.length() > 12000 ? c.substring(0, 12000) : c);
                } else {
                    files.append("\n=== ").append(f).append(" === (new file)\n");
                }
            }
            String system = """
                    You are an implementation agent in a governed SDLC pipeline for a Spring Boot 3 WebFlux (Java 17) service.
                    Return ONLY a JSON object: {"changes":[{"op":"CREATE|APPEND|REPLACE|INSERT_AFTER|INSERT_BEFORE","path":"...","anchor":"exact existing text, must occur exactly once (omit for CREATE/APPEND)","text":"..."}]}.
                    Never hard-code secrets, never disable tests, never log client IPs. Keep edits minimal and compilable.""";
            String user = "Task " + taskId + ": " + task.title() + "\nAcceptance: " + task.acs()
                    + "\nDesign:\n" + Json.str(design.get("markdown"))
                    + (ctx.feedback() == null ? "" : "\nFeedback from previous attempt:\n" + ctx.feedback())
                    + "\nCurrent files:" + files;
            String raw;
            try {
                raw = llm.complete(system, user, 8000);
            } catch (LlmClient.LlmUnavailableException e) {
                throw new TransientAgentException(e.getMessage(), e);
            }
            String json = raw.trim();
            if (json.startsWith("```")) json = json.replaceAll("^```(json)?", "").replaceAll("```\\s*$", "").trim();
            List<FileChange> changes = new ArrayList<>();
            try {
                for (Object o : Json.list(Json.parseObject(json).get("changes"))) changes.add(FileChange.fromJson(Json.map(o)));
            } catch (IllegalArgumentException e) {
                throw new TransientAgentException("LLM returned malformed JSON: " + e.getMessage());
            }
            if (changes.isEmpty()) throw new TransientAgentException("LLM proposed no changes");
            PolicyEngine.Verdict v = ctx.applyChanges(injectFaults(ctx, changes), "Task " + taskId + " (LLM)");
            return result(ctx, taskId, changes, v, "llm:" + llm.describe());
        }
    }
}
