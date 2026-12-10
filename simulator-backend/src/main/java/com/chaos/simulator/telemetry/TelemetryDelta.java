package com.chaos.simulator.telemetry;

/**
 * Before/after comparison around a chaos burst.
 *
 * @param heapDeltaMb heap growth in MB (negative if GC ran in between), or null if unknown
 */
public record TelemetryDelta(TelemetrySnapshot before, TelemetrySnapshot after, Double heapDeltaMb) {

    public static TelemetryDelta between(TelemetrySnapshot before, TelemetrySnapshot after) {
        Double delta = before.hasHeap() && after.hasHeap()
                ? Math.round((after.heapUsedMb() - before.heapUsedMb()) * 10) / 10.0
                : null;
        return new TelemetryDelta(before, after, delta);
    }

    /** True when the target went from healthy to anything else during the burst. */
    public boolean healthDegraded() {
        return "UP".equals(before.healthStatus()) && !"UP".equals(after.healthStatus());
    }
}
