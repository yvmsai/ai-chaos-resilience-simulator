package com.chaos.simulator.run;

import com.chaos.simulator.domain.FocusMode;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Body of {@code POST /api/chaos-runs}.
 *
 * @param concurrencyLevel requests in flight at once (default 20)
 * @param totalRequests    requests in the burst (default 100)
 */
public record StartChaosRunRequest(
        @NotNull Long targetServiceId,
        @NotNull FocusMode focusMode,
        @Min(1) @Max(200) Integer concurrencyLevel,
        @Min(1) @Max(1000) Integer totalRequests
) {

    public int concurrencyOrDefault() {
        return concurrencyLevel == null ? 20 : concurrencyLevel;
    }

    public int totalRequestsOrDefault() {
        return totalRequests == null ? 100 : totalRequests;
    }
}
