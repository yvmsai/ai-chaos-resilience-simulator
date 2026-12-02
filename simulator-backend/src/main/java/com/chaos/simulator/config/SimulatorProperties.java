package com.chaos.simulator.config;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Typed view of the {@code simulator.*} block in application.yml.
 *
 * <p>Since Spring Boot 3, a record annotated with {@code @ConfigurationProperties} is bound
 * through its canonical constructor: values are read once at startup, converted
 * ("3s" becomes a Duration, a comma-separated string becomes a List) and are immutable.
 */
@ConfigurationProperties(prefix = "simulator")
public record SimulatorProperties(DemoVictim demoVictim, OpenApi openapi, Cors cors) {

    public record DemoVictim(String baseUrl, String actuatorUrl) {

        /** Falls back to {baseUrl}/actuator when no separate management URL is configured. */
        public String resolvedActuatorUrl() {
            if (actuatorUrl != null && !actuatorUrl.isBlank()) {
                return stripTrailingSlash(actuatorUrl);
            }
            return stripTrailingSlash(baseUrl) + "/actuator";
        }

        public String openApiUrl() {
            return stripTrailingSlash(baseUrl) + "/v3/api-docs";
        }
    }

    public record OpenApi(Duration connectTimeout, Duration readTimeout) {
    }

    public record Cors(List<String> allowedOrigins) {
    }

    static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
