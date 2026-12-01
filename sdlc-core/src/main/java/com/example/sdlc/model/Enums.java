package com.example.sdlc.model;

/** Shared enumerations for the orchestration model. */
public final class Enums {

    private Enums() {
    }

    public enum StageStatus {
        PENDING, RUNNING, AWAITING_APPROVAL, SUCCEEDED, FAILED, INVALIDATED, SKIPPED, SUPERSEDED, ROLLED_BACK;

        public boolean isTerminalSuccess() {
            return this == SUCCEEDED || this == SKIPPED;
        }
    }

    public enum RunStatus {
        RUNNING, PAUSED, COMPLETED, FAILED_ROLLED_BACK, SAFE_STOPPED, REJECTED
    }

    public enum RiskLevel {
        LOW, MEDIUM, HIGH, CRITICAL;

        public boolean atLeast(RiskLevel other) {
            return compareTo(other) >= 0;
        }
    }

    public enum Severity {
        INFO, WARNING, BLOCKER, CRITICAL
    }

    /** How much the agents may do without a human (see ApprovalPolicy). */
    public enum Autonomy {
        /** L0: every stage output is reviewed by a human. */
        SUPERVISED,
        /** L1 (default): humans approve high-impact actions, protected changes, clarifications and release. */
        GUARDED,
        /** L2: humans only answer blocking clarifications and sign off the release. */
        AUTONOMOUS
    }

    public enum ScenarioType {
        GREENFIELD, BROWNFIELD, AMBIGUOUS
    }
}
