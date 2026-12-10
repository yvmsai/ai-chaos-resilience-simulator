package com.chaos.simulator.defense;

import java.util.List;
import java.util.Map;

import com.chaos.simulator.domain.FocusMode;
import com.chaos.simulator.load.AttackResult;

/**
 * Evidence handed to the Defender agent. Contains only aggregate results and response
 * snippets: never credentials such as the run's auth header.
 */
public record DefenderInput(
        String targetName,
        FocusMode focusMode,
        int concurrencyLevel,
        int totalRequests,
        long failedRequests,
        long rejectedRequests,
        Map<AttackResult.Outcome, Long> outcomeCounts,
        Map<Integer, Long> statusCodeCounts,
        long p50LatencyMs,
        long p95LatencyMs,
        long peakLatencyMs,
        Double heapDeltaMb,
        Double heapBeforeMb,
        Double heapAfterMb,
        String healthBefore,
        String healthAfter,
        List<String> attackCategories,
        List<AttackResult> sampleFailures
) {

    public double failureRate() {
        return totalRequests == 0 ? 0 : (double) failedRequests / totalRequests;
    }

    public long count(AttackResult.Outcome outcome) {
        return outcomeCounts.getOrDefault(outcome, 0L);
    }

    public boolean healthDegraded() {
        return "UP".equals(healthBefore) && healthAfter != null && !"UP".equals(healthAfter);
    }
}
