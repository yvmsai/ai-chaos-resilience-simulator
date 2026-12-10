package com.chaos.simulator.load;

import java.util.List;
import java.util.Map;

/** Aggregate statistics for one burst, plus a few example failures for the Healer agent. */
public record LoadRunReport(
        int concurrencyLevel,
        int totalRequests,
        long failedRequests,
        long rejectedRequests,
        long peakLatencyMs,
        long p50LatencyMs,
        long p95LatencyMs,
        long wallClockMs,
        Map<AttackResult.Outcome, Long> outcomeCounts,
        Map<Integer, Long> statusCodeCounts,
        List<AttackResult> sampleFailures
) {
}
