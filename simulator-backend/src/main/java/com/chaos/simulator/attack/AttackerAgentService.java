package com.chaos.simulator.attack;

import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;

import com.chaos.simulator.domain.FocusMode;
import com.chaos.simulator.openapi.EndpointSpec;

import lombok.extern.slf4j.Slf4j;

/**
 * The Attacker agent: asks an LLM (via Spring AI's ChatClient) to design adversarial
 * payloads for the target's endpoints, mapped straight into {@link AttackPayload} records.
 *
 * <p>When no OpenAI key is configured, or the model call fails or returns nothing usable,
 * it falls back to {@link HeuristicPayloadGenerator} so a run can still go ahead.
 */
@Slf4j
@Service
public class AttackerAgentService {

    static final int DEFAULT_PAYLOAD_COUNT = 10;
    static final String KEY_NOT_CONFIGURED = "not-configured";

    private static final String SYSTEM_PROMPT = """
            You are the Attacker agent in an authorized chaos-engineering simulator. You design
            adversarial HTTP requests against a test microservice the user owns, so its weaknesses
            can be found and fixed before production. Target resilience flaws: unbounded memory
            growth, thread-pool exhaustion, missing input validation, unhandled exceptions.
            Only use the endpoints you are given.
            """;

    private final ChatClient chatClient;
    private final HeuristicPayloadGenerator heuristics;
    private final boolean aiConfigured;

    public AttackerAgentService(ChatClient.Builder chatClientBuilder,
                                HeuristicPayloadGenerator heuristics,
                                @Value("${spring.ai.openai.api-key:" + KEY_NOT_CONFIGURED + "}") String apiKey) {
        // ChatClient.Builder is auto-configured by the OpenAI starter around its ChatModel.
        this.chatClient = chatClientBuilder.defaultSystem(SYSTEM_PROMPT).build();
        this.heuristics = heuristics;
        this.aiConfigured = apiKey != null && !apiKey.isBlank() && !KEY_NOT_CONFIGURED.equals(apiKey);
    }

    public boolean usesAi() {
        return aiConfigured;
    }

    public List<AttackPayload> generatePayloads(List<EndpointSpec> endpoints, FocusMode focusMode) {
        return generatePayloads(endpoints, focusMode, DEFAULT_PAYLOAD_COUNT);
    }

    public List<AttackPayload> generatePayloads(List<EndpointSpec> endpoints, FocusMode focusMode, int count) {
        if (endpoints.isEmpty()) {
            throw new IllegalArgumentException("Target exposes no endpoints to attack");
        }
        if (!aiConfigured) {
            log.info("SPRING_AI_OPENAI_API_KEY not set; using heuristic payload generator");
            return heuristics.generate(endpoints, focusMode, count);
        }
        try {
            List<AttackPayload> payloads = askModel(endpoints, focusMode, count);
            if (!payloads.isEmpty()) {
                return payloads;
            }
            log.warn("Model returned no usable payloads; falling back to heuristics");
        } catch (RuntimeException e) {
            log.warn("Attacker model call failed ({}); falling back to heuristics", e.getMessage());
        }
        return heuristics.generate(endpoints, focusMode, count);
    }

    private List<AttackPayload> askModel(List<EndpointSpec> endpoints, FocusMode focusMode, int count) {
        // entity(ParameterizedTypeReference) wires a BeanOutputConverter for List<AttackPayload>:
        //  1. it generates a JSON Schema from the AttackPayload record components,
        //  2. appends "respond only with JSON matching this schema" to the user message,
        //  3. strips any ``` fences from the reply and lets Jackson build the records through
        //     their canonical constructors.
        // The anonymous subclass {} keeps the generic type List<AttackPayload> available at
        // runtime, which type erasure would otherwise remove.
        List<AttackPayload> raw = chatClient.prompt()
                .user(u -> u.text(userPrompt())
                        .param("count", count)
                        .param("focus", focusMode.name())
                        .param("focusGuidance", focusGuidance(focusMode))
                        .param("token", AttackPayload.UNIQUE_ID_TOKEN)
                        .param("endpoints", describe(endpoints)))
                .call()
                .entity(new ParameterizedTypeReference<List<AttackPayload>>() {
                });

        if (raw == null) {
            return List.of();
        }
        // Never trust model output blindly: keep only payloads aimed at a declared endpoint.
        return raw.stream()
                .filter(p -> p != null && p.endpoint() != null && p.method() != null)
                .map(AttackerAgentService::normalize)
                .filter(p -> targetsKnownEndpoint(p, endpoints))
                .limit(count)
                .toList();
    }

    private static String userPrompt() {
        // Spring AI renders {placeholders} with StringTemplate; the UNIQUE_ID token is passed
        // as a parameter because its literal braces would otherwise be read as a template.
        return """
                Generate exactly {count} adversarial request payloads for focus mode {focus}.
                {focusGuidance}

                Rules:
                - "endpoint" is a concrete path: replace every path variable (shown in braces) with a value.
                - "method" is the upper-case HTTP verb declared for that endpoint.
                - "jsonBody" is the raw request body as a string, or null when the endpoint takes no body.
                  It may be deliberately malformed or violate the schema.
                - Wherever an identifier should be unique per request (orderId, path ids), write the literal
                  token {token}; the load runner replaces it with a fresh UUID on every request.
                - Cover a variety of categories: missing required fields, null values, wrong types,
                  oversized strings (thousands of characters), extreme or negative numbers, empty and huge
                  arrays, high-cardinality unique IDs.
                - "attackCategory" is a short UPPER_SNAKE_CASE label; "reasoning" is one sentence.

                Endpoints (method, path, resolved request-body JSON Schema):
                {endpoints}
                """;
    }

    static String focusGuidance(FocusMode focusMode) {
        return switch (focusMode) { // Java 14+ switch expression: exhaustive over the enum
            case EDGE_CASE_PAYLOADS -> "Focus on input validation: malformed, missing, null, wrong-type and boundary values.";
            case MEMORY_STRESS -> "Focus on memory growth: unique IDs on every request and very large string or array fields.";
            case TRAFFIC_BURST -> "Focus on valid-looking requests with unique IDs that reach the slowest code path, "
                    + "so a concurrent burst saturates worker threads.";
            case MIXED -> "Mix input-validation, memory-growth and traffic-burst payloads.";
        };
    }

    static String describe(List<EndpointSpec> endpoints) {
        return endpoints.stream()
                .map(e -> "- " + e.method() + " " + e.path()
                        + (e.schemaJson() == null ? " (no body)" : "\n  schema: " + e.schemaJson()))
                .collect(Collectors.joining("\n"));
    }

    private static AttackPayload normalize(AttackPayload p) {
        String endpoint = p.endpoint().trim();
        if (!endpoint.startsWith("/")) {
            endpoint = "/" + endpoint;
        }
        String body = p.jsonBody() == null || p.jsonBody().isBlank() || "null".equals(p.jsonBody().trim())
                ? null : p.jsonBody();
        return new AttackPayload(endpoint, p.method().trim().toUpperCase(Locale.ROOT), body,
                p.attackCategory() == null ? "UNSPECIFIED" : p.attackCategory(),
                p.reasoning());
    }

    /** True if the payload's method and path match one of the declared path templates. */
    static boolean targetsKnownEndpoint(AttackPayload p, List<EndpointSpec> endpoints) {
        String path = p.endpoint().split("\\?", 2)[0];
        return endpoints.stream().anyMatch(e -> e.method().equals(p.method())
                && path.matches(e.path().replaceAll("\\{[^/]+}", "[^/]+")));
    }
}
