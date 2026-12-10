package com.chaos.simulator.run;

import java.time.Instant;

import com.chaos.simulator.domain.ChaosRun;
import com.chaos.simulator.domain.FocusMode;
import com.chaos.simulator.domain.RunStatus;

public record ChaosRunResponse(
        Long id,
        Long targetServiceId,
        RunStatus status,
        FocusMode focusMode,
        int concurrencyLevel,
        long totalRequests,
        long failedRequests,
        long peakLatencyMs,
        double memoryDeltaMb,
        String failureReason,
        Instant createdAt
) {

    public static ChaosRunResponse from(ChaosRun run) {
        return new ChaosRunResponse(run.getId(), run.getTargetServiceId(), run.getStatus(), run.getFocusMode(),
                run.getConcurrencyLevel(), run.getTotalRequests(), run.getFailedRequests(), run.getPeakLatencyMs(),
                run.getMemoryDeltaMb(), run.getFailureReason(), run.getCreatedAt());
    }
}
