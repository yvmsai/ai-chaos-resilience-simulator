package com.chaos.simulator.registry;

import org.hibernate.validator.constraints.URL;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/services}. Bean Validation annotations on record components
 * are enforced when the controller parameter is marked {@code @Valid}.
 *
 * @param openApiUrl  optional; defaults to {baseUrl}/v3/api-docs
 * @param actuatorUrl optional; defaults to {baseUrl}/actuator
 */
public record RegisterServiceRequest(
        @NotBlank @Size(max = 255) String name,
        @NotBlank @URL(regexp = "^https?://.*") String baseUrl,
        @URL(regexp = "^https?://.*") String openApiUrl,
        @URL(regexp = "^https?://.*") String actuatorUrl
) {
}
