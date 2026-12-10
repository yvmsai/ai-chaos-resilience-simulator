package com.chaos.simulator.attack;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.chaos.simulator.TestFixtures;
import com.chaos.simulator.domain.FocusMode;
import com.chaos.simulator.openapi.EndpointSpec;
import com.chaos.simulator.openapi.OpenApiParserService;
import com.fasterxml.jackson.databind.ObjectMapper;

class HeuristicPayloadGeneratorTest {

    private final HeuristicPayloadGenerator generator = new HeuristicPayloadGenerator();
    private final ObjectMapper mapper = new ObjectMapper();

    private static List<EndpointSpec> victimEndpoints() {
        return new OpenApiParserService(org.springframework.web.client.RestClient.builder(),
                new com.chaos.simulator.config.SimulatorProperties(null,
                        new com.chaos.simulator.config.SimulatorProperties.OpenApi(java.time.Duration.ofSeconds(1), java.time.Duration.ofSeconds(1)),
                        null))
                .parse(TestFixtures.victimOpenApi());
    }

    @ParameterizedTest
    @EnumSource(FocusMode.class)
    void producesTenPayloadsAimedAtDeclaredEndpoints(FocusMode mode) {
        List<EndpointSpec> endpoints = victimEndpoints();

        List<AttackPayload> payloads = generator.generate(endpoints, mode, 10);

        assertThat(payloads).hasSize(10)
                .allSatisfy(p -> assertThat(AttackerAgentService.targetsKnownEndpoint(
                        new AttackPayload(p.endpoint().replace("{{UNIQUE_ID}}", "x"), p.method(), null, null, null),
                        endpoints)).as(p.endpoint()).isTrue());
    }

    @Test
    void bodiesAreValidJsonExceptTheDeliberatelyMalformedOne() {
        for (AttackPayload p : generator.generate(victimEndpoints(), FocusMode.MIXED, 10)) {
            if (p.jsonBody() == null || "MALFORMED_JSON".equals(p.attackCategory())) {
                continue;
            }
            assertThat(isJson(p.jsonBody())).as(p.attackCategory()).isTrue();
        }
    }

    @Test
    void memoryStressUsesUniqueIdsAndLargeBodies() {
        List<AttackPayload> payloads = generator.generate(victimEndpoints(), FocusMode.MEMORY_STRESS, 10);

        assertThat(payloads).anySatisfy(p -> assertThat(p.jsonBody()).contains("{{UNIQUE_ID}}").hasSizeGreaterThan(50_000));
        assertThat(payloads).anySatisfy(p -> assertThat(p.endpoint()).isEqualTo("/api/orders/{{UNIQUE_ID}}"));
    }

    private boolean isJson(String text) {
        try {
            mapper.readTree(text);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
