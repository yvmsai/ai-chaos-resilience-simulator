package com.chaos.simulator.registry;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.chaos.simulator.config.SimulatorProperties;
import com.chaos.simulator.domain.TargetService;
import com.chaos.simulator.openapi.EndpointSpec;
import com.chaos.simulator.openapi.OpenApiParserService;
import com.chaos.simulator.repository.TargetServiceRepository;

import jakarta.validation.Valid;

/** Registers the microservices the simulator is allowed to attack. */
@RestController
@RequestMapping("/api/services")
public class ServiceRegistryController {

    private final TargetServiceRepository repository;
    private final OpenApiParserService openApiParser;
    private final SimulatorProperties properties;

    public ServiceRegistryController(TargetServiceRepository repository,
                                     OpenApiParserService openApiParser,
                                     SimulatorProperties properties) {
        this.repository = repository;
        this.openApiParser = openApiParser;
        this.properties = properties;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public TargetServiceResponse register(@Valid @RequestBody RegisterServiceRequest request) {
        String baseUrl = trimSlash(request.baseUrl());
        TargetService saved = repository.save(TargetService.builder()
                .name(request.name().trim())
                .baseUrl(baseUrl)
                .openApiUrl(isBlank(request.openApiUrl()) ? baseUrl + "/v3/api-docs" : request.openApiUrl())
                .actuatorUrl(isBlank(request.actuatorUrl()) ? baseUrl + "/actuator" : trimSlash(request.actuatorUrl()))
                .build());
        return TargetServiceResponse.from(saved);
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<TargetServiceResponse> list() {
        return repository.findAllByOrderByCreatedAtDesc().stream()
                .map(TargetServiceResponse::from)
                .toList(); // Stream.toList() (Java 16+) returns an unmodifiable list
    }

    /** Default URLs for the bundled victim service, driven by DEMO_VICTIM_URL. */
    @GetMapping("/demo-preset")
    public DemoPreset demoPreset() {
        SimulatorProperties.DemoVictim victim = properties.demoVictim();
        return new DemoPreset(
                "target-victim-service",
                trimSlash(victim.baseUrl()),
                victim.openApiUrl(),
                victim.resolvedActuatorUrl());
    }

    /** Live-discovers the attack surface of a registered service from its OpenAPI document. */
    @GetMapping("/{id}/endpoints")
    public List<EndpointSpec> endpoints(@PathVariable("id") Long id) {
        TargetService target = repository.findById(id)
                .orElseThrow(() -> new TargetServiceNotFoundException(id));
        return openApiParser.fetchEndpoints(target.getOpenApiUrl());
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String trimSlash(String url) {
        String trimmed = url.trim();
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }
}
