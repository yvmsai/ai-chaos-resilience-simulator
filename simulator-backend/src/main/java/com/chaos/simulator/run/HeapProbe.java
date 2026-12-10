package com.chaos.simulator.run;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.chaos.simulator.config.SimulatorProperties;

import lombok.extern.slf4j.Slf4j;

/**
 * Reads the target's heap usage from its Actuator {@code jvm.memory.used} gauge (area=heap).
 * Heap use rises and falls with garbage collection, so a single delta is an indicator,
 * not a precise leak measurement.
 */
@Slf4j
@Component
public class HeapProbe {

    private final RestClient restClient;

    public HeapProbe(RestClient.Builder builder, SimulatorProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.openapi().connectTimeout());
        factory.setReadTimeout(properties.openapi().readTimeout());
        this.restClient = builder.requestFactory(factory).build();
    }

    /** Heap used in MB, or empty when the target has no reachable Actuator metrics. */
    public Optional<Double> heapUsedMb(String actuatorUrl) {
        if (actuatorUrl == null || actuatorUrl.isBlank()) {
            return Optional.empty();
        }
        try {
            Map<?, ?> body = restClient.get()
                    .uri(actuatorUrl + "/metrics/jvm.memory.used?tag=area:heap")
                    .retrieve()
                    .body(Map.class);
            if (body != null && body.get("measurements") instanceof List<?> m && !m.isEmpty()
                    && m.get(0) instanceof Map<?, ?> first && first.get("value") instanceof Number value) {
                return Optional.of(value.doubleValue() / (1024 * 1024));
            }
        } catch (RuntimeException e) {
            log.warn("Could not read heap metric from {}: {}", actuatorUrl, e.getMessage());
        }
        return Optional.empty();
    }
}
