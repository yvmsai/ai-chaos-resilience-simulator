package com.chaos.simulator.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Limits and timeouts for {@code ChaosLoadRunnerService} ({@code simulator.load.*}). */
@ConfigurationProperties(prefix = "simulator.load")
public record LoadProperties(
        Duration requestTimeout,
        Duration connectTimeout,
        Duration burstTimeout,
        int maxConcurrency,
        int maxTotalRequests
) {
}
