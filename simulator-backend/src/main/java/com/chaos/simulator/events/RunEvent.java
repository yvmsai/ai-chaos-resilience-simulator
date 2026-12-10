package com.chaos.simulator.events;

import java.time.Instant;

/**
 * One SSE event. Serialized by Jackson into the {@code data:} line of the event frame.
 *
 * @param sequence 1-based position within the run; also sent as the SSE {@code id:}
 * @param data     step-specific payload (endpoint list, report, diagnosis...), may be null
 */
public record RunEvent(long runId, long sequence, RunEventType type, String message, Instant timestamp, Object data) {
}
