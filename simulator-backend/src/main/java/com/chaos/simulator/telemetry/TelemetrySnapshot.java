package com.chaos.simulator.telemetry;

import java.time.Instant;

/**
 * Point-in-time reading of a target's Actuator endpoints.
 *
 * @param healthStatus Actuator health status (UP, DOWN, ...) or UNREACHABLE
 * @param heapUsedMb   jvm.memory.used{area=heap} in MB, or null if the metric was unavailable
 */
public record TelemetrySnapshot(String healthStatus, Double heapUsedMb, Instant capturedAt) {

    public static final String UNREACHABLE = "UNREACHABLE";

    public boolean hasHeap() {
        return heapUsedMb != null;
    }
}
