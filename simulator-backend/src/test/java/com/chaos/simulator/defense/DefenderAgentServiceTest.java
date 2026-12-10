package com.chaos.simulator.defense;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import com.chaos.simulator.domain.FocusMode;
import com.chaos.simulator.domain.Severity;
import com.chaos.simulator.load.AttackResult;
import com.chaos.simulator.load.AttackResult.Outcome;
import com.fasterxml.jackson.databind.ObjectMapper;

class DefenderAgentServiceTest {

    private static DefenderInput input(long failed, long p95, Double heapDelta, List<AttackResult> samples, Map<Outcome, Long> outcomes) {
        return new DefenderInput("victim", FocusMode.MIXED, 50, 100, failed, 10, outcomes, Map.of(500, failed),
                200, p95, p95 + 50, heapDelta, 100.0, heapDelta == null ? null : 100 + heapDelta, "UP", "UP",
                List.of("MISSING_FIELDS"), samples);
    }

    private static final AttackResult NPE_SAMPLE = new AttackResult("/api/orders", "POST", "MISSING_FIELDS",
            Outcome.SERVER_ERROR, 500, 12, "{\"status\":500,\"error\":\"Internal Server Error\"}");

    private static DefenderAgentService agent(ChatModel model, String key) {
        return new DefenderAgentService(ChatClient.builder(model), new HeuristicDefender(), new ObjectMapper(), key);
    }

    @Test
    void mapsModelJsonOntoDiagnosisAndSendsTheEvidence() {
        AtomicReference<Prompt> sent = new AtomicReference<>();
        ChatModel model = prompt -> {
            sent.set(prompt);
            return new ChatResponse(List.of(new Generation(new AssistantMessage("""
                    {"rootCauseSummary": "Null orderId reaches ConcurrentHashMap.put.",
                     "severity": "high",
                     "suggestedPatchDiff": "--- a/OrderRequest.java\\n+++ b/OrderRequest.java\\n+ @NotBlank String orderId"}
                    """))));
        };

        DefenseDiagnosis d = agent(model, "sk-test").diagnose(input(30, 300, 2.0, List.of(NPE_SAMPLE), Map.of(Outcome.SERVER_ERROR, 30L)));

        assertThat(d.rootCauseSummary()).contains("ConcurrentHashMap");
        assertThat(d.severity()).isEqualTo("HIGH");                // normalized from "high"
        assertThat(d.suggestedPatchDiff()).contains("@NotBlank");
        assertThat(sent.get().getContents())
                .contains("Principal Site Reliability Engineer")
                .contains("\"failedRequests\" : 30", "MISSING_FIELDS", "\"p95LatencyMs\" : 300")
                .contains("\"rootCauseSummary\"");                  // BeanOutputConverter schema
    }

    @Test
    void unknownSeverityFallsBackToComputedLevel() {
        ChatModel model = prompt -> new ChatResponse(List.of(new Generation(new AssistantMessage(
                "{\"rootCauseSummary\": \"x\", \"severity\": \"P1-ish\", \"suggestedPatchDiff\": \"\"}"))));

        DefenseDiagnosis d = agent(model, "sk-test").diagnose(input(60, 300, null, List.of(), Map.of(Outcome.SERVER_ERROR, 60L)));

        assertThat(d.severity()).isEqualTo("CRITICAL"); // 60% failure rate
    }

    @Test
    void heuristicDefenderMatchesEachFailureSignatureToAFix() {
        DefenderInput in = input(40, 1_800, 35.0, List.of(NPE_SAMPLE),
                Map.of(Outcome.SERVER_ERROR, 40L, Outcome.TIMEOUT, 0L));

        DefenseDiagnosis d = agent(prompt -> {
            throw new AssertionError("no key: model must not be called");
        }, DefenderAgentService.KEY_NOT_CONFIGURED).diagnose(in);

        assertThat(d.rootCauseSummary()).startsWith("[heuristic]")
                .contains("Unvalidated input", "Thread saturation", "Memory growth");
        assertThat(d.suggestedPatchDiff())
                .contains("@Valid @RequestBody", "@NotBlank")            // validation fix
                .contains("resilience4j:", "timeout-duration")           // timeout / breaker YAML
                .contains("Caffeine.newBuilder()", "maximumSize(10_000)"); // bounded cache
        assertThat(d.severity()).isEqualTo(Severity.HIGH.name());       // 40% failures
    }

    @Test
    void healthyRunIsLowSeverityWithNoPatch() {
        DefenseDiagnosis d = new HeuristicDefender().diagnose(input(0, 150, 1.0, List.of(), Map.of(Outcome.SUCCESS, 100L)));

        assertThat(d.severity()).isEqualTo("LOW");
        assertThat(d.rootCauseSummary()).contains("No resilience failures");
    }
}
