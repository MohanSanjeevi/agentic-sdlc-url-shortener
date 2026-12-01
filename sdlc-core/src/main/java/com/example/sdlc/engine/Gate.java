package com.example.sdlc.engine;

import java.util.function.Function;

/** Entry / exit condition of a stage. Evaluated by the orchestrator, never by the agent itself. */
public record Gate(String name, Function<RunContext, Result> check) {

    public record Result(boolean passed, String message) {
        public static Result pass(String m) {
            return new Result(true, m);
        }

        public static Result fail(String m) {
            return new Result(false, m);
        }
    }

    public Result evaluate(RunContext ctx) {
        try {
            return check.apply(ctx);
        } catch (RuntimeException e) {
            return Result.fail("Gate error: " + e.getMessage());
        }
    }
}
