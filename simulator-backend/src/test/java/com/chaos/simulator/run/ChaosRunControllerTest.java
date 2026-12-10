package com.chaos.simulator.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import com.chaos.simulator.TestFixtures;
import com.chaos.simulator.domain.ChaosRun;
import com.chaos.simulator.domain.RunStatus;
import com.chaos.simulator.domain.TargetService;
import com.chaos.simulator.repository.ChaosRunRepository;
import com.chaos.simulator.repository.TargetServiceRepository;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * End-to-end run against an in-process fake victim. No OpenAI key is configured in tests,
 * so the Attacker agent uses its heuristic generator.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ChaosRunControllerTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TargetServiceRepository targets;

    @Autowired
    private ChaosRunRepository runs;

    private HttpServer victim;
    private String base;

    @BeforeEach
    void startFakeVictim() throws IOException {
        byte[] spec = TestFixtures.victimOpenApi().getBytes(StandardCharsets.UTF_8);
        victim = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        victim.setExecutor(Executors.newFixedThreadPool(16));
        victim.createContext("/v3/api-docs", ex -> respond(ex, 200, spec));
        // Crashes on empty objects, like an unvalidated controller dereferencing a null field.
        victim.createContext("/api/orders", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            int status = "GET".equals(ex.getRequestMethod()) ? 404 : body.equals("{}") ? 500 : 201;
            respond(ex, status, "{}".getBytes(StandardCharsets.UTF_8));
        });
        victim.start();
        base = "http://127.0.0.1:" + victim.getAddress().getPort();
    }

    @AfterEach
    void stopFakeVictim() {
        victim.stop(0);
    }

    @Test
    void runsAChaosBurstAndPersistsTheResults() throws Exception {
        TargetService target = targets.save(TargetService.builder()
                .name("fake-victim").baseUrl(base).openApiUrl(base + "/v3/api-docs").build());

        mvc.perform(post("/api/chaos-runs").contentType(MediaType.APPLICATION_JSON).content("""
                        {"targetServiceId": %d, "focusMode": "EDGE_CASE_PAYLOADS", "concurrencyLevel": 8, "totalRequests": 60}
                        """.formatted(target.getId())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.run.status").value("COMPLETED"))
                .andExpect(jsonPath("$.run.totalRequests").value(60))
                .andExpect(jsonPath("$.payloads.length()").value(10))
                .andExpect(jsonPath("$.report.outcomeCounts.SERVER_ERROR").isNumber())
                .andExpect(jsonPath("$.report.failedRequests").isNumber());

        ChaosRun saved = runs.findByTargetServiceIdOrderByCreatedAtDesc(target.getId()).get(0);
        assertThat(saved.getStatus()).isEqualTo(RunStatus.COMPLETED);
        assertThat(saved.getFailedRequests()).isPositive(); // the "{}" MISSING_FIELDS payload crashed it

        mvc.perform(get("/api/chaos-runs/{id}", saved.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.focusMode").value("EDGE_CASE_PAYLOADS"));
    }

    @Test
    void unreachableTargetMarksTheRunFailed() throws Exception {
        TargetService target = targets.save(TargetService.builder()
                .name("dead").baseUrl("http://127.0.0.1:1").openApiUrl("http://127.0.0.1:1/v3/api-docs").build());

        mvc.perform(post("/api/chaos-runs").contentType(MediaType.APPLICATION_JSON).content("""
                        {"targetServiceId": %d, "focusMode": "TRAFFIC_BURST"}
                        """.formatted(target.getId())))
                .andExpect(status().isBadGateway());

        assertThat(runs.findByTargetServiceIdOrderByCreatedAtDesc(target.getId()))
                .singleElement().satisfies(r -> assertThat(r.getStatus()).isEqualTo(RunStatus.FAILED));
    }

    @Test
    void validatesRunParameters() throws Exception {
        mvc.perform(post("/api/chaos-runs").contentType(MediaType.APPLICATION_JSON).content("""
                        {"targetServiceId": 1, "focusMode": "TRAFFIC_BURST", "concurrencyLevel": 0, "totalRequests": 5000}
                        """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.concurrencyLevel").exists())
                .andExpect(jsonPath("$.errors.totalRequests").exists());
    }

    private static void respond(HttpExchange ex, int status, byte[] body) throws IOException {
        ex.sendResponseHeaders(status, body.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(body);
        }
    }
}
