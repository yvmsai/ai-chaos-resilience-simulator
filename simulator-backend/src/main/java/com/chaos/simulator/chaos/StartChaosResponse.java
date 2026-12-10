package com.chaos.simulator.chaos;

import com.chaos.simulator.domain.RunStatus;

/** Returned immediately by POST /api/chaos/run; the run continues in the background. */
public record StartChaosResponse(Long runId, RunStatus status, String streamUrl, String detailsUrl) {
}
