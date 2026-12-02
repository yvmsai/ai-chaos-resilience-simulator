package com.chaos.simulator.registry;

/** Ready-to-register URLs for the bundled target-victim-service. */
public record DemoPreset(String name, String baseUrl, String openApiUrl, String actuatorUrl) {
}
