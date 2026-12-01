package com.example.sdlc.playbook;

import com.example.sdlc.workspace.FileChange;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * A reusable engineering capability ("skill") the deterministic agents can apply to the target codebase.
 * It holds everything a senior engineer would write down: normalized requirement, acceptance criteria,
 * impacted code, design decisions (ADRs), risks and an ordered task breakdown with concrete changes.
 * With an LLM configured, the same structure is the contract the LLM output must satisfy.
 */
public record Recipe(
        String id,
        String title,
        String nature,
        List<String> keywords,
        String problem,
        List<String> functional,
        List<String> nonFunctional,
        List<Ac> acceptance,
        List<String> impactedFiles,
        List<String> callSiteProbes,
        boolean schemaChange,
        List<String> apiChanges,
        List<String> components,
        List<Adr> adrs,
        List<Risk> risks,
        List<Task> tasks,
        List<String> assumptions,
        List<String> outOfScope) {

    public record Ac(String id, String text) {
    }

    public record Adr(String id, String title, String context, List<String> options, String decision,
                      String consequences) {
    }

    public record Risk(String id, String description, String likelihood, String impact, String mitigation) {
    }

    public enum Kind { IMPL, TEST, DOC }

    public record Task(String id, String title, Kind kind, List<String> files, List<String> dependsOn,
                       List<String> acs, Function<Map<String, Object>, List<FileChange>> changes) {
    }

    public List<Task> tasks(Kind kind) {
        return tasks.stream().filter(t -> t.kind() == kind).toList();
    }
}
