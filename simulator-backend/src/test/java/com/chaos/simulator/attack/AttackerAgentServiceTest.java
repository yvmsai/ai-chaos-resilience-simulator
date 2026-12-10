package com.chaos.simulator.attack;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import com.chaos.simulator.domain.FocusMode;
import com.chaos.simulator.openapi.EndpointSpec;

class AttackerAgentServiceTest {

    private static final List<EndpointSpec> ENDPOINTS = List.of(
            new EndpointSpec("/api/orders", "POST",
                    "{\"type\":\"object\",\"properties\":{\"orderId\":{\"type\":\"string\"},\"totalAmount\":{\"type\":\"number\"}}}"),
            new EndpointSpec("/api/orders/{id}", "GET", null));

    /** What a real model might send back: fenced, one bad endpoint, one lower-case verb. */
    private static final String MODEL_REPLY = """
            ```json
            [
              {"endpoint": "/api/orders", "method": "POST",
               "jsonBody": "{\\"orderId\\": \\"{{UNIQUE_ID}}\\", \\"totalAmount\\": -1}",
               "attackCategory": "EXTREME_NUMBERS", "reasoning": "Negative totals."},
              {"endpoint": "api/orders/{{UNIQUE_ID}}", "method": "get", "jsonBody": null,
               "attackCategory": "HIGH_CARDINALITY_ID", "reasoning": "Cache misses."},
              {"endpoint": "/admin/shutdown", "method": "POST", "jsonBody": "{}",
               "attackCategory": "OUT_OF_SCOPE", "reasoning": "Not a declared endpoint."}
            ]
            ```
            """;

    @Test
    void mapsModelJsonIntoRecordsAndDropsUndeclaredEndpoints() {
        AtomicReference<Prompt> sent = new AtomicReference<>();
        ChatModel model = prompt -> {
            sent.set(prompt);
            return new ChatResponse(List.of(new Generation(new AssistantMessage(MODEL_REPLY))));
        };
        AttackerAgentService agent = new AttackerAgentService(ChatClient.builder(model), new HeuristicPayloadGenerator(), "sk-test");

        List<AttackPayload> payloads = agent.generatePayloads(ENDPOINTS, FocusMode.MEMORY_STRESS);

        assertThat(payloads).hasSize(2);
        assertThat(payloads.get(0).attackCategory()).isEqualTo("EXTREME_NUMBERS");
        assertThat(payloads.get(0).jsonBody()).contains("{{UNIQUE_ID}}");
        assertThat(payloads.get(1).method()).isEqualTo("GET");               // normalized verb
        assertThat(payloads.get(1).endpoint()).startsWith("/api/orders/");  // leading slash added
        assertThat(payloads.get(1).jsonBody()).isNull();

        String promptText = sent.get().getContents();
        assertThat(promptText)
                .contains("MEMORY_STRESS", "{{UNIQUE_ID}}", "POST /api/orders", "\"orderId\"")
                .contains("\"attackCategory\"");                            // BeanOutputConverter schema
    }

    @Test
    void usesHeuristicsWhenNoApiKeyIsConfigured() {
        ChatModel model = prompt -> {
            throw new AssertionError("model must not be called without a key");
        };
        AttackerAgentService agent = new AttackerAgentService(ChatClient.builder(model), new HeuristicPayloadGenerator(),
                AttackerAgentService.KEY_NOT_CONFIGURED);

        List<AttackPayload> payloads = agent.generatePayloads(ENDPOINTS, FocusMode.EDGE_CASE_PAYLOADS);

        assertThat(payloads).hasSize(10).allSatisfy(p -> assertThat(p.reasoning()).startsWith("[heuristic]"));
    }

    @Test
    void fallsBackToHeuristicsWhenTheModelFails() {
        ChatModel model = prompt -> {
            throw new IllegalStateException("429 rate limited");
        };
        AttackerAgentService agent = new AttackerAgentService(ChatClient.builder(model), new HeuristicPayloadGenerator(), "sk-test");

        assertThat(agent.generatePayloads(ENDPOINTS, FocusMode.TRAFFIC_BURST)).hasSize(10);
    }

    @Test
    void matchesConcretePathsAgainstTemplates() {
        assertThat(AttackerAgentService.targetsKnownEndpoint(
                new AttackPayload("/api/orders/abc", "GET", null, "X", "r"), ENDPOINTS)).isTrue();
        assertThat(AttackerAgentService.targetsKnownEndpoint(
                new AttackPayload("/api/orders/abc/extra", "GET", null, "X", "r"), ENDPOINTS)).isFalse();
        assertThat(AttackerAgentService.targetsKnownEndpoint(
                new AttackPayload("/api/orders", "DELETE", null, "X", "r"), ENDPOINTS)).isFalse();
    }
}
