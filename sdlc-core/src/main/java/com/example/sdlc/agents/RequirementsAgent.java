package com.example.sdlc.agents;

import com.example.sdlc.engine.AgentContext;
import com.example.sdlc.governance.Approvals;
import com.example.sdlc.model.Artifact;
import com.example.sdlc.model.Decision;
import com.example.sdlc.model.Enums.RiskLevel;
import com.example.sdlc.playbook.Playbook;
import com.example.sdlc.playbook.Recipe;
import com.example.sdlc.util.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Requirement understanding: interprets intent, detects ambiguity, asks blocking clarification
 * questions through a human checkpoint, and normalizes the request into a clear engineering problem
 * (functional + non-functional requirements, acceptance criteria, assumptions, out-of-scope).
 */
public final class RequirementsAgent implements Agent {

    @Override
    public String name() {
        return "requirements-agent";
    }

    @Override
    public Output run(AgentContext ctx) throws Exception {
        Output out = new Output();
        String original = ctx.scenario().requirement();
        List<String> amendments = ctx.run().amendments();
        String fullText = original + (amendments.isEmpty() ? "" : "\n" + String.join("\n", amendments));

        Set<String> intents = new LinkedHashSet<>(Playbook.detectIntents(fullText));
        List<Playbook.Clarification> questions = Playbook.clarificationsFor(fullText);
        List<String> vague = Playbook.vagueTerms(fullText);

        // Answers already given in an earlier version are reused (never ask the human twice).
        // Read directly (not via ctx.input) so this stage does not consume its own output.
        Map<String, String> answers = new LinkedHashMap<>();
        Optional<Artifact> previous = ctx.run().artifacts().latest("requirements");
        previous.ifPresent(a -> Json.map(Json.map(((Map<?, ?>) a.data()).get("ambiguity")).get("answers"))
                .forEach((k, v) -> answers.put(k, String.valueOf(v))));

        List<Playbook.Clarification> unanswered = questions.stream().filter(q -> !answers.containsKey(q.id())).toList();
        if (!unanswered.isEmpty()) {
            List<Object> qs = new ArrayList<>();
            for (Playbook.Clarification q : unanswered) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", q.id());
                m.put("question", q.question());
                List<String> opts = new ArrayList<>();
                q.options().forEach((k, v) -> opts.add(k + ") " + v));
                m.put("options", opts);
                m.put("default", q.defaultAnswer());
                m.put("blocking", q.blocking());
                qs.add(m);
            }
            ctx.note("Ambiguity detected: vague terms " + vague + "; " + unanswered.size() + " clarification question(s)");
            Approvals.Decision d = ctx.askHuman(Approvals.Kind.CLARIFICATION, RiskLevel.MEDIUM,
                    "Requirement is ambiguous (" + String.join(", ", vague) + "). Please clarify before design.",
                    Map.of("questions", qs, "requirement", fullText));
            answers.putAll(d.answers());
        }

        List<String> nfr = new ArrayList<>();
        List<String> outOfScope = new ArrayList<>();
        List<String> assumptions = new ArrayList<>();
        List<Object> questionLog = new ArrayList<>();
        for (Playbook.Clarification q : questions) {
            String ans = answers.get(q.id());
            boolean assumed = false;
            if (ans == null || ans.isBlank()) {
                ans = q.defaultAnswer();
                answers.put(q.id(), ans);
                assumed = true;
                out.decision(Decision.of(ctx.stageId(), "ASSUMPTION", q.id() + " unanswered; assumed default '" + ans + "'",
                        "No human answer available; defaults are the most conservative option", name(), List.of()));
                assumptions.add(q.id() + ": assumed '" + ans + "' (no answer given)");
            }
            Playbook.ParsedAnswer pa = Playbook.parse(ans);
            for (String opt : pa.options()) {
                String recipe = q.optionRecipe().get(opt);
                if (recipe != null) {
                    intents.add(recipe);
                } else if (q.options().containsKey(opt) && !q.id().equals("Q-SCOPE")) {
                    outOfScope.add(q.options().get(opt) + " (selected, but needs a product decision: not implemented)");
                }
            }
            if (q.id().equals("Q-SCOPE")) {
                outOfScope.add("Enterprise features beyond the selected items (SSO, multi-tenancy): follow-up epic");
            }
            if (!pa.note().isBlank()) nfr.add("Clarified target (" + q.id() + "): " + pa.note());
            questionLog.add(Map.of("id", q.id(), "question", q.question(), "answer", ans, "assumed", assumed));
        }

        List<Object> functional = new ArrayList<>();
        List<Object> acceptance = new ArrayList<>();
        List<String> titles = new ArrayList<>();
        int fr = 0;
        for (String id : intents) {
            Recipe r = Playbook.require(id);
            titles.add(r.title());
            for (String f : r.functional()) functional.add(Map.of("id", "FR-" + (++fr), "text", f, "intent", id));
            nfr.addAll(r.nonFunctional());
            for (Recipe.Ac ac : r.acceptance()) acceptance.add(Map.of("id", ac.id(), "text", ac.text(), "intent", id));
            assumptions.addAll(r.assumptions());
            outOfScope.addAll(r.outOfScope());
        }

        double score = Math.min(1.0, vague.size() * 0.25 + (Playbook.detectIntents(fullText).isEmpty() ? 0.5 : 0.0));
        Map<String, Object> ambiguity = new LinkedHashMap<>();
        ambiguity.put("score", score);
        ambiguity.put("vagueTerms", vague);
        ambiguity.put("questions", questionLog);
        ambiguity.put("answers", answers);
        ambiguity.put("resolved", true);

        Map<String, Object> req = new LinkedHashMap<>();
        req.put("title", ctx.scenario().title());
        req.put("type", ctx.scenario().type().name());
        req.put("originalText", original);
        req.put("amendments", amendments);
        req.put("normalizedProblem", intents.isEmpty() ? "No actionable intent identified"
                : "Deliver: " + String.join("; ", titles) + ".");
        req.put("intents", new ArrayList<>(intents));
        req.put("functional", functional);
        req.put("nonFunctional", nfr);
        req.put("acceptanceCriteria", acceptance);
        req.put("assumptions", assumptions);
        req.put("outOfScope", outOfScope);
        req.put("ambiguity", ambiguity);
        req.put("markdown", markdown(req));
        out.artifact("requirements", req);
        out.decision(Decision.of(ctx.stageId(), "REQUIREMENT", "Normalized into intents " + intents,
                "Keyword intent detection + clarification answers" + (amendments.isEmpty() ? "" : " + " + amendments.size() + " amendment(s)"),
                name(), List.of()));
        return out;
    }

    @SuppressWarnings("unchecked")
    private static String markdown(Map<String, Object> r) {
        StringBuilder sb = new StringBuilder("# Requirements: ").append(r.get("title")).append("\n\n");
        sb.append("**Original request:** ").append(r.get("originalText")).append("\n\n");
        for (String a : (List<String>) r.get("amendments")) sb.append("**Amendment:** ").append(a).append("\n\n");
        sb.append("**Normalized problem:** ").append(r.get("normalizedProblem")).append("\n\n");
        Map<String, Object> amb = (Map<String, Object>) r.get("ambiguity");
        sb.append("## Ambiguity (score ").append(amb.get("score")).append(")\n\n");
        List<Object> qs = (List<Object>) amb.get("questions");
        if (qs.isEmpty()) sb.append("No vague terms detected.\n\n");
        for (Object o : qs) {
            Map<String, Object> q = (Map<String, Object>) o;
            sb.append("- **").append(q.get("id")).append("** ").append(q.get("question")).append(" → `")
                    .append(q.get("answer")).append('`').append(Boolean.TRUE.equals(q.get("assumed")) ? " _(assumed)_" : "")
                    .append('\n');
        }
        sb.append("\n## Functional requirements\n\n");
        for (Object o : (List<Object>) r.get("functional")) {
            Map<String, Object> f = (Map<String, Object>) o;
            sb.append("- ").append(f.get("id")).append(" [").append(f.get("intent")).append("] ").append(f.get("text")).append('\n');
        }
        sb.append("\n## Non-functional requirements\n\n");
        for (Object o : (List<Object>) r.get("nonFunctional")) sb.append("- ").append(o).append('\n');
        sb.append("\n## Acceptance criteria\n\n");
        for (Object o : (List<Object>) r.get("acceptanceCriteria")) {
            Map<String, Object> a = (Map<String, Object>) o;
            sb.append("- **").append(a.get("id")).append("** ").append(a.get("text")).append('\n');
        }
        sb.append("\n## Assumptions\n\n");
        for (Object o : (List<Object>) r.get("assumptions")) sb.append("- ").append(o).append('\n');
        sb.append("\n## Out of scope\n\n");
        for (Object o : (List<Object>) r.get("outOfScope")) sb.append("- ").append(o).append('\n');
        return sb.toString();
    }
}
