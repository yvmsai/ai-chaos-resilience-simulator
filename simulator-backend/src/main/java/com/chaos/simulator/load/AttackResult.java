package com.chaos.simulator.load;

/**
 * Outcome of one HTTP request fired by the load runner.
 *
 * @param statusCode   HTTP status, or 0 when no response arrived (timeout, connection error)
 * @param latencyMs    wall-clock time from send to response (or to failure)
 * @param errorMessage response snippet for 5xx, or the exception message; null on success
 */
public record AttackResult(
        String endpoint,
        String method,
        String attackCategory,
        Outcome outcome,
        int statusCode,
        long latencyMs,
        String errorMessage
) {

    public enum Outcome {
        /** 2xx/3xx. */
        SUCCESS,
        /** 4xx: the target correctly refused bad input. A defense, not a failure. */
        REJECTED,
        /** 5xx: unhandled error inside the target. */
        SERVER_ERROR,
        /** No response within the per-request timeout. */
        TIMEOUT,
        /** Connection refused or reset. */
        CONNECTION_ERROR,
        /** The payload could not even be turned into a request (e.g. illegal URL characters). */
        INVALID_REQUEST
    }

    /** Failures are what the Healer agent must fix: crashes, hangs and dropped connections. */
    public boolean failed() {
        return outcome == Outcome.SERVER_ERROR || outcome == Outcome.TIMEOUT || outcome == Outcome.CONNECTION_ERROR;
    }
}
