package com.example.sdlc.engine;

import com.example.sdlc.agents.Agent;
import com.example.sdlc.governance.Approvals;
import com.example.sdlc.model.Enums.RiskLevel;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Declarative definition of one node in the SDLC dependency graph.
 * The orchestrator owns execution semantics; the agent only produces outputs.
 */
public final class StageSpec {

    public record RetryPolicy(int maxAttempts, Duration initialBackoff, double multiplier) {
        public static RetryPolicy of(int max) {
            return new RetryPolicy(max, Duration.ofMillis(200), 2.0);
        }

        public Duration backoff(int attempt) {
            return Duration.ofMillis((long) (initialBackoff.toMillis() * Math.pow(multiplier, attempt - 1)));
        }
    }

    /** Non-linear back-edge: when this stage fails, re-run {@code targets} (prefix match) up to maxCycles times. */
    public record RemediationPolicy(List<String> targets, int maxCycles) {
    }

    final String id;
    final String phase;
    final Agent agent;
    Agent fallback;
    final List<String> dependsOn = new ArrayList<>();
    final List<String> inputs = new ArrayList<>();
    final List<Gate> entryGates = new ArrayList<>();
    final List<Gate> exitGates = new ArrayList<>();
    RetryPolicy retry = RetryPolicy.of(2);
    RemediationPolicy remediation;
    /** Dynamic risk; when it returns >= the autonomy threshold a human reviews the output. */
    Function<RunContext, RiskLevel> outputRisk = ctx -> RiskLevel.LOW;
    Approvals.Kind reviewKind = Approvals.Kind.OUTPUT_REVIEW;
    int maxReviewCycles = 2;
    boolean dynamic;

    private StageSpec(String id, String phase, Agent agent) {
        this.id = id;
        this.phase = phase;
        this.agent = agent;
    }

    public static StageSpec stage(String id, String phase, Agent agent) {
        return new StageSpec(id, phase, agent);
    }

    public StageSpec dependsOn(String... ids) {
        dependsOn.addAll(List.of(ids));
        return this;
    }

    public StageSpec inputs(String... keys) {
        inputs.addAll(List.of(keys));
        return this;
    }

    public StageSpec entry(Gate g) {
        entryGates.add(g);
        return this;
    }

    public StageSpec exit(Gate g) {
        exitGates.add(g);
        return this;
    }

    public StageSpec retry(RetryPolicy p) {
        retry = p;
        return this;
    }

    public StageSpec fallback(Agent a) {
        fallback = a;
        return this;
    }

    public StageSpec remediation(RemediationPolicy p) {
        remediation = p;
        return this;
    }

    public StageSpec review(Approvals.Kind kind, Function<RunContext, RiskLevel> risk) {
        reviewKind = kind;
        outputRisk = risk;
        return this;
    }

    public StageSpec dynamic() {
        dynamic = true;
        return this;
    }

    public String id() {
        return id;
    }

    public String phase() {
        return phase;
    }

    public List<String> dependsOnList() {
        return List.copyOf(dependsOn);
    }

    public List<String> inputList() {
        return List.copyOf(inputs);
    }

    public Agent agent() {
        return agent;
    }
}
