package com.chaos.simulator.chaos;

import com.chaos.simulator.domain.FocusMode;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/chaos/run}.
 *
 * @param totalRequests optional burst size (default 100)
 * @param authHeader    optional Authorization header value sent with attack traffic only;
 *                      never persisted, logged, or shown to the LLM
 */
public record StartChaosRequest(
        @NotNull Long serviceId,
        @NotNull FocusMode focusMode,
        @Min(1) @Max(200) Integer concurrencyLevel,
        @Min(1) @Max(1000) Integer totalRequests,
        @Size(max = 4096) String authHeader
) {

    public int concurrencyOrDefault() {
        return concurrencyLevel == null ? 20 : concurrencyLevel;
    }

    public int totalRequestsOrDefault() {
        return totalRequests == null ? 100 : totalRequests;
    }

    public boolean hasAuthHeader() {
        return authHeader != null && !authHeader.isBlank();
    }

    /** Records print every component by default; keep the credential out of logs. */
    @Override
    public String toString() {
        return "StartChaosRequest[serviceId=" + serviceId + ", focusMode=" + focusMode
                + ", concurrencyLevel=" + concurrencyLevel + ", totalRequests=" + totalRequests
                + ", authHeader=" + (hasAuthHeader() ? "<redacted>" : "none") + "]";
    }
}
