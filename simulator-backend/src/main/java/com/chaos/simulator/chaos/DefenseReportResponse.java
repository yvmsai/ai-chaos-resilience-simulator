package com.chaos.simulator.chaos;

import java.time.Instant;

import com.chaos.simulator.domain.DefenseReport;
import com.chaos.simulator.domain.Severity;

public record DefenseReportResponse(
        Long id,
        Long chaosRunId,
        String rootCauseSummary,
        Severity severity,
        String suggestedPatchDiff,
        Instant createdAt
) {

    static DefenseReportResponse from(DefenseReport r) {
        return new DefenseReportResponse(r.getId(), r.getChaosRunId(), r.getRootCauseSummary(), r.getSeverity(),
                r.getSuggestedPatchDiff(), r.getCreatedAt());
    }
}
