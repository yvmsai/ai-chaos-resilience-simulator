package com.chaos.simulator.defense;

import java.util.Locale;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.chaos.simulator.domain.Severity;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import lombok.extern.slf4j.Slf4j;

/**
 * The Defender agent: reads the evidence from a chaos run and asks an LLM, acting as a
 * Principal SRE, for a root cause, a severity and a concrete patch.
 *
 * <p>Without an OpenAI key, or when the call fails, {@link HeuristicDefender} produces a
 * rule-based diagnosis with the same shape.
 */
@Slf4j
@Service
public class DefenderAgentService {

    static final String KEY_NOT_CONFIGURED = "not-configured";

    private static final String SYSTEM_PROMPT = """
            You are a Principal Site Reliability Engineer reviewing the results of an authorized chaos
            experiment against a Java 17 Spring Boot 3 microservice. Diagnose the most likely root causes
            from the evidence and propose production-grade fixes. Be specific and concise.
            """;

    private static final String USER_PROMPT = """
            Chaos run evidence (JSON):
            {evidence}

            How to read it:
            - SERVER_ERROR = HTTP 5xx (unhandled exception in the service). TIMEOUT = no response in time.
              REJECTED = HTTP 4xx, the service correctly refused bad input (not a failure).
            - heapDeltaMb is heap growth across the burst; GC can make it noisy or negative.
            - Latency far above the single-request time under high concurrency suggests request-thread
              exhaustion caused by blocking calls without timeouts.

            Respond with:
            - rootCauseSummary: 2-5 sentences naming each failure mode and its probable cause.
            - severity: exactly one of LOW, MEDIUM, HIGH, CRITICAL.
            - suggestedPatchDiff: a unified diff (--- a/... +++ b/...) with exact Java code fixes, e.g.
              Bean Validation (@Valid, @NotBlank, @Positive) for 5xx on bad input, a bounded Caffeine cache
              (maximumSize + expireAfterWrite) instead of an unbounded map, and Resilience4j TimeLimiter /
              CircuitBreaker / Bulkhead protection with the matching application.yml block for slow
              downstream calls. Include only fixes the evidence supports.
            """;

    private final ChatClient chatClient;
    private final HeuristicDefender heuristics;
    private final ObjectMapper evidenceMapper;
    private final boolean aiConfigured;

    public DefenderAgentService(ChatClient.Builder chatClientBuilder,
                                HeuristicDefender heuristics,
                                ObjectMapper objectMapper,
                                @Value("${spring.ai.openai.api-key:" + KEY_NOT_CONFIGURED + "}") String apiKey) {
        // ChatClient.Builder is prototype-scoped: this builder is separate from the Attacker's,
        // so the two agents keep different default system prompts.
        this.chatClient = chatClientBuilder.defaultSystem(SYSTEM_PROMPT).build();
        this.heuristics = heuristics;
        this.evidenceMapper = objectMapper.copy().enable(SerializationFeature.INDENT_OUTPUT);
        this.aiConfigured = apiKey != null && !apiKey.isBlank() && !KEY_NOT_CONFIGURED.equals(apiKey);
    }

    public boolean usesAi() {
        return aiConfigured;
    }

    public DefenseDiagnosis diagnose(DefenderInput input) {
        if (!aiConfigured) {
            return heuristics.diagnose(input);
        }
        try {
            // entity(Class) builds a BeanOutputConverter<DefenseDiagnosis>: the record's JSON
            // Schema is appended to the prompt and the reply is parsed back with Jackson.
            DefenseDiagnosis diagnosis = chatClient.prompt()
                    .user(u -> u.text(USER_PROMPT).param("evidence", toJson(input)))
                    .call()
                    .entity(DefenseDiagnosis.class);
            if (diagnosis != null && diagnosis.rootCauseSummary() != null && !diagnosis.rootCauseSummary().isBlank()) {
                return new DefenseDiagnosis(diagnosis.rootCauseSummary().trim(),
                        normalizeSeverity(diagnosis.severity(), input).name(),
                        diagnosis.suggestedPatchDiff());
            }
            log.warn("Defender model returned an empty diagnosis; using heuristics");
        } catch (RuntimeException e) {
            log.warn("Defender model call failed ({}); using heuristics", e.getMessage());
        }
        return heuristics.diagnose(input);
    }

    /** Maps the model's free-text severity onto the enum, falling back to the rule-based level. */
    Severity normalizeSeverity(String severity, DefenderInput input) {
        if (severity != null) {
            try {
                return Severity.valueOf(severity.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                // e.g. "Severe" or "P1": fall through to the computed severity
            }
        }
        return heuristics.severity(input);
    }

    private String toJson(DefenderInput input) {
        try {
            return evidenceMapper.writeValueAsString(input);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
