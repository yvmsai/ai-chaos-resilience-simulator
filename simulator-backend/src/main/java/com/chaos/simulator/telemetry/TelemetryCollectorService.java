package com.chaos.simulator.telemetry;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.chaos.simulator.config.SimulatorProperties;

import lombok.extern.slf4j.Slf4j;

/**
 * Reads a target's Spring Boot Actuator endpoints:
 * {@code {actuatorUrl}/health} and {@code {actuatorUrl}/metrics/jvm.memory.used?tag=area:heap}.
 *
 * <p>Never throws: an unreachable or locked-down Actuator yields a snapshot with
 * status UNREACHABLE and no heap value, so a chaos run can continue without telemetry.
 */
@Slf4j
@Service
public class TelemetryCollectorService {

    private final RestClient restClient;

    public TelemetryCollectorService(RestClient.Builder builder, SimulatorProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.openapi().connectTimeout());
        factory.setReadTimeout(properties.openapi().readTimeout());
        this.restClient = builder.requestFactory(factory).build();
    }

    public TelemetrySnapshot snapshot(String actuatorUrl) {
        if (actuatorUrl == null || actuatorUrl.isBlank()) {
            return new TelemetrySnapshot(TelemetrySnapshot.UNREACHABLE, null, Instant.now());
        }
        return new TelemetrySnapshot(health(actuatorUrl), heapUsedMb(actuatorUrl), Instant.now());
    }

    private String health(String actuatorUrl) {
        try {
            Map<?, ?> body = restClient.get().uri(actuatorUrl + "/health").retrieve().body(Map.class);
            return body != null && body.get("status") instanceof String s ? s : "UNKNOWN";
        } catch (HttpStatusCodeException e) {
            // Actuator answers 503 with {"status":"DOWN"} when a health indicator fails.
            Map<?, ?> body = e.getResponseBodyAs(Map.class);
            return body != null && body.get("status") instanceof String s ? s : "HTTP_" + e.getStatusCode().value();
        } catch (RestClientException e) {
            log.warn("Health check failed for {}: {}", actuatorUrl, e.getMessage());
            return TelemetrySnapshot.UNREACHABLE;
        }
    }

    private Double heapUsedMb(String actuatorUrl) {
        try {
            // Micrometer exposes one gauge per memory pool; the area:heap tag makes Actuator
            // sum the heap pools (Eden + Survivor + Old Gen) into a single measurement.
            Map<?, ?> body = restClient.get()
                    .uri(actuatorUrl + "/metrics/jvm.memory.used?tag=area:heap")
                    .retrieve()
                    .body(Map.class);
            if (body != null && body.get("measurements") instanceof List<?> m && !m.isEmpty()
                    && m.get(0) instanceof Map<?, ?> first && first.get("value") instanceof Number value) {
                return Math.round(value.doubleValue() / (1024 * 1024) * 10) / 10.0;
            }
        } catch (RestClientException e) {
            log.warn("Heap metric unavailable for {}: {}", actuatorUrl, e.getMessage());
        }
        return null;
    }
}
