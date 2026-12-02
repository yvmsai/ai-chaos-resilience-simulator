package com.chaos.simulator.registry;

import java.time.Instant;

import com.chaos.simulator.domain.TargetService;

/** API view of a {@link TargetService}; keeps the HTTP contract independent of the table. */
public record TargetServiceResponse(
        Long id,
        String name,
        String baseUrl,
        String openApiUrl,
        String actuatorUrl,
        Instant createdAt
) {

    static TargetServiceResponse from(TargetService entity) {
        return new TargetServiceResponse(
                entity.getId(),
                entity.getName(),
                entity.getBaseUrl(),
                entity.getOpenApiUrl(),
                entity.getActuatorUrl(),
                entity.getCreatedAt());
    }
}
