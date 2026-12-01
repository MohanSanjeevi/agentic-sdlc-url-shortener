package com.example.sdlc.llm;

/**
 * Provider-neutral LLM port. LLM output is always treated as untrusted: it passes through the same
 * exit gates, policy engine and human checkpoints as any other agent output.
 */
public interface LlmClient {

    boolean available();

    String complete(String system, String user, int maxTokens) throws LlmUnavailableException;

    String describe();

    class LlmUnavailableException extends Exception {
        public LlmUnavailableException(String m) {
            super(m);
        }

        public LlmUnavailableException(String m, Throwable cause) {
            super(m, cause);
        }
    }

    /** Used when no API key is configured (offline, deterministic runs). */
    LlmClient NONE = new LlmClient() {
        @Override
        public boolean available() {
            return false;
        }

        @Override
        public String complete(String system, String user, int maxTokens) throws LlmUnavailableException {
            throw new LlmUnavailableException("No LLM configured (set ANTHROPIC_API_KEY to enable)");
        }

        @Override
        public String describe() {
            return "none (deterministic playbook mode)";
        }
    };
}
