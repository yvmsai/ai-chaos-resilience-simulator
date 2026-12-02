package com.chaos.simulator;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

public final class TestFixtures {

    private TestFixtures() {
    }

    /** The real /v3/api-docs captured from target-victim-service (OpenAPI 3.1). */
    public static String victimOpenApi() {
        try (InputStream in = TestFixtures.class.getResourceAsStream("/victim-openapi.json")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
