package com.chaos.simulator.chaos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.chaos.simulator.FakeVictim;
import com.chaos.simulator.domain.TargetService;
import com.chaos.simulator.repository.TargetServiceRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Full async pipeline against an in-process fake victim; heuristic agents (no OpenAI key in tests). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ChaosControllerTest {

    private static final List<String> STEPS = List.of("STEP_PARSING_OPENAPI", "STEP_ATTACKER_GENERATING",
            "STEP_EXECUTING_SPIKE", "STEP_DEFENDER_ANALYZING", "STEP_COMPLETED");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TargetServiceRepository targets;

    @Autowired
    private ObjectMapper json;

    private FakeVictim victim;
    private TargetService target;

    @BeforeEach
    void setUp() throws Exception {
        victim = new FakeVictim();
        String base = victim.baseUrl();
        target = targets.save(TargetService.builder().name("fake-victim").baseUrl(base)
                .openApiUrl(base + "/v3/api-docs").actuatorUrl(base + "/actuator").build());
    }

    @AfterEach
    void tearDown() {
        victim.close();
    }

    private long startRun(String body) throws Exception {
        String response = mvc.perform(post("/api/chaos/run").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        JsonNode node = json.readTree(response);
        assertThat(node.get("streamUrl").asText()).isEqualTo("/api/chaos/stream/" + node.get("runId").asLong());
        return node.get("runId").asLong();
    }

    /** Opens the SSE stream and waits until the server completes it; returns the raw frames. */
    private String readStream(long runId) throws Exception {
        MvcResult result = mvc.perform(get("/api/chaos/stream/{id}", runId).accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted())
                .andReturn();
        result.getAsyncResult(30_000); // blocks until emitter.complete()
        return result.getResponse().getContentAsString();
    }

    @Test
    void runsAsynchronouslyStreamsEveryStepAndStoresTheDefenseReport() throws Exception {
        long runId = startRun("""
                {"serviceId": %d, "focusMode": "EDGE_CASE_PAYLOADS", "concurrencyLevel": 8,
                 "totalRequests": 60, "authHeader": "Bearer test-token"}
                """.formatted(target.getId()));

        String frames = readStream(runId);

        // Every step arrives, in pipeline order, as a named SSE event with an id.
        int last = -1;
        for (String step : STEPS) {
            int at = frames.indexOf("event:" + step);
            assertThat(at).as(step).isGreaterThan(last);
            last = at;
        }
        assertThat(frames).contains("id:1", "data:{\"runId\":" + runId)
                .doesNotContain("Bearer test-token");                     // credential never streamed
        assertThat(victim.lastHeaders).containsEntry("Authorization", "Bearer test-token"); // but sent to the target

        mvc.perform(get("/api/chaos/runs/{id}", runId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.status").value("COMPLETED"))
                .andExpect(jsonPath("$.run.totalRequests").value(60))
                .andExpect(jsonPath("$.run.failedRequests").isNumber())
                .andExpect(jsonPath("$.run.memoryDeltaMb").value(25.0))   // fake heap grows 25 MB per read
                .andExpect(jsonPath("$.defenseReport.severity").isString())
                .andExpect(jsonPath("$.defenseReport.rootCauseSummary").value(org.hamcrest.Matchers.containsString("Unvalidated input")))
                .andExpect(jsonPath("$.defenseReport.suggestedPatchDiff").value(org.hamcrest.Matchers.containsString("Caffeine")));
    }

    @Test
    void lateSubscriberGetsTheFullHistoryReplayed() throws Exception {
        long runId = startRun("""
                {"serviceId": %d, "focusMode": "TRAFFIC_BURST", "concurrencyLevel": 4, "totalRequests": 8}
                """.formatted(target.getId()));
        readStream(runId); // first viewer waits for completion

        String replay = readStream(runId); // second viewer connects after the run ended

        STEPS.forEach(step -> assertThat(replay).contains("event:" + step));
    }

    @Test
    void unreachableTargetEndsWithStepFailed() throws Exception {
        TargetService dead = targets.save(TargetService.builder().name("dead").baseUrl("http://127.0.0.1:1")
                .openApiUrl("http://127.0.0.1:1/v3/api-docs").build());
        long runId = startRun("""
                {"serviceId": %d, "focusMode": "MIXED"}
                """.formatted(dead.getId()));

        String frames = readStream(runId);

        assertThat(frames).contains("event:STEP_PARSING_OPENAPI", "event:STEP_FAILED").doesNotContain("event:STEP_COMPLETED");
        mvc.perform(get("/api/chaos/runs/{id}", runId))
                .andExpect(jsonPath("$.run.status").value("FAILED"))
                .andExpect(jsonPath("$.run.failureReason").value(org.hamcrest.Matchers.containsString("Could not fetch")))
                .andExpect(jsonPath("$.defenseReport").doesNotExist());
    }

    @Test
    void unknownRunsAre404() throws Exception {
        mvc.perform(get("/api/chaos/runs/999999")).andExpect(status().isNotFound());
        mvc.perform(get("/api/chaos/stream/999999").accept(MediaType.TEXT_EVENT_STREAM)).andExpect(status().isNotFound());
        mvc.perform(post("/api/chaos/run").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"serviceId\": 999999, \"focusMode\": \"MIXED\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void validatesRequest() throws Exception {
        mvc.perform(post("/api/chaos/run").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"focusMode\": \"MIXED\", \"concurrencyLevel\": 0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.serviceId").exists())
                .andExpect(jsonPath("$.errors.concurrencyLevel").exists());
    }
}
