package com.example.sdlc.playbook;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Registry of engineering recipes plus the knowledge used to understand requirements:
 * intent keywords and a catalogue of vague terms that must be clarified before design.
 */
public final class Playbook {

    private static final Map<String, Recipe> RECIPES = new LinkedHashMap<>();

    static {
        for (Recipe r : List.of(LinkHealthRecipe.recipe(), MaxClicksRecipe.recipe(),
                SecurityAndPerfRecipes.trustedProxy(), SecurityAndPerfRecipes.ssrfGuard(),
                SecurityAndPerfRecipes.negativeCache())) {
            RECIPES.put(r.id(), r);
        }
    }

    private Playbook() {
    }

    public static List<Recipe> all() {
        return List.copyOf(RECIPES.values());
    }

    public static Optional<Recipe> byId(String id) {
        return Optional.ofNullable(RECIPES.get(id));
    }

    public static Recipe require(String id) {
        return byId(id).orElseThrow(() -> new IllegalArgumentException("Unknown recipe " + id));
    }

    /** Recipes whose intent keywords appear in the text, in playbook order. */
    public static List<String> detectIntents(String text) {
        String t = text.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (Recipe r : RECIPES.values()) {
            if (r.keywords().stream().anyMatch(t::contains)) out.add(r.id());
        }
        return out;
    }

    // ------------------------------------------------------------------ ambiguity knowledge

    /** A clarification question raised when a vague term is found; options map to recipes. */
    public record Clarification(String id, String trigger, String question, Map<String, String> options,
                                Map<String, String> optionRecipe, String defaultAnswer, boolean blocking) {
    }

    private static final List<Clarification> CATALOGUE = List.of(
            new Clarification("Q-SEC", "secure|security|safer|harden|hardening",
                    "'More secure' against what? Pick the threats to address in this iteration.",
                    linked("a", "Fix client-IP spoofing via X-Forwarded-For (rate-limit bypass + analytics poisoning)",
                            "b", "Block shortening of private / cloud-metadata addresses (SSRF precondition)",
                            "c", "API-key authentication on management APIs (not in playbook: needs product decision)"),
                    linked("a", "TRUSTED_PROXY", "b", "SSRF_GUARD"),
                    "a,b", true),
            new Clarification("Q-PERF", "fast|faster|performance|speed|latency|quick",
                    "'Faster' for which path and what target? (e.g. 'a; p99 < 50ms')",
                    linked("a", "Redirect path under bot/scanner traffic: add a negative cache for unknown codes",
                            "b", "No change: current cached redirect path is sufficient"),
                    linked("a", "NEGATIVE_CACHE"),
                    "a; p99 < 50ms", true),
            new Clarification("Q-SCOPE", "enterprise|robust|scalable|better|improve|world-class|production-ready",
                    "What does 'enterprise-ready' include for this release?",
                    linked("a", "SSO / multi-tenancy (out of scope for this service iteration)",
                            "b", "Only what was selected above",
                            "c", "Defer: capture as follow-up epic"),
                    Map.of(), "b", false));

    private static Map<String, String> linked(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    public static List<Clarification> clarificationsFor(String text) {
        String t = text.toLowerCase(Locale.ROOT);
        List<Clarification> out = new ArrayList<>();
        for (Clarification c : CATALOGUE) {
            if (Pattern.compile("\\b(" + c.trigger() + ")\\b").matcher(t).find()) out.add(c);
        }
        return out;
    }

    public static List<String> vagueTerms(String text) {
        String t = text.toLowerCase(Locale.ROOT);
        Set<String> found = new LinkedHashSet<>();
        for (Clarification c : CATALOGUE) {
            Matcher m = Pattern.compile("\\b(" + c.trigger() + ")\\b").matcher(t);
            while (m.find()) found.add(m.group(1));
        }
        return new ArrayList<>(found);
    }

    /** Parses answers like "a,b" or "a; p99 < 50ms" into chosen option letters + free-text note. */
    public static ParsedAnswer parse(String answer) {
        if (answer == null) return new ParsedAnswer(List.of(), "");
        String[] parts = answer.split(";", 2);
        List<String> letters = new ArrayList<>();
        for (String s : parts[0].split("[,\\s]+")) {
            if (s.trim().matches("[a-z]")) letters.add(s.trim());
        }
        return new ParsedAnswer(letters, parts.length > 1 ? parts[1].trim() : "");
    }

    public record ParsedAnswer(List<String> options, String note) {
    }
}
