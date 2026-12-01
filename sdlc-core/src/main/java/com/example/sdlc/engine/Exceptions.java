package com.example.sdlc.engine;

/** Failure taxonomy that drives retry / fallback / rollback / safe-stop decisions. */
public final class Exceptions {

    private Exceptions() {
    }

    /** Worth retrying with backoff (timeouts, flaky tools, rate limits, LLM hiccups). */
    public static class TransientAgentException extends RuntimeException {
        public TransientAgentException(String m) {
            super(m);
        }

        public TransientAgentException(String m, Throwable cause) {
            super(m, cause);
        }
    }

    /** Deterministic failure: retrying the same agent will not help; try the fallback agent. */
    public static class PermanentAgentException extends RuntimeException {
        public PermanentAgentException(String m) {
            super(m);
        }

        public PermanentAgentException(String m, Throwable cause) {
            super(m, cause);
        }
    }

    /** A guardrail was breached; the orchestrator must halt, roll back and preserve evidence. */
    public static class SafeStopException extends RuntimeException {
        public SafeStopException(String m) {
            super(m);
        }
    }

    /** A human rejected an action; not retried automatically. */
    public static class ApprovalRejectedException extends RuntimeException {
        private final String feedback;

        public ApprovalRejectedException(String m, String feedback) {
            super(m);
            this.feedback = feedback;
        }

        public String feedback() {
            return feedback;
        }
    }
}
