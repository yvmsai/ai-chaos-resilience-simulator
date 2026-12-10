package com.chaos.simulator.events;

/** Progress events streamed to the frontend over SSE, in pipeline order. */
public enum RunEventType {
    STEP_PARSING_OPENAPI,
    STEP_ATTACKER_GENERATING,
    STEP_EXECUTING_SPIKE,
    STEP_DEFENDER_ANALYZING,
    STEP_COMPLETED,
    /** Terminal event for a run that could not finish (e.g. target unreachable). */
    STEP_FAILED;

    public boolean isTerminal() {
        return this == STEP_COMPLETED || this == STEP_FAILED;
    }
}
