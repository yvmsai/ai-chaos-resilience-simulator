package com.chaos.simulator.registry;

import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import com.chaos.simulator.TestFixtures;
import com.chaos.simulator.repository.TargetServiceRepository;
import com.chaos.simulator.domain.TargetService;
import com.sun.net.httpserver.HttpServer;

@SpringBootTest(properties = {
        "simulator.demo-victim.base-url=http://victim:8081/",
        "simulator.demo-victim.actuator-url=http://victim:9081/actuator"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ServiceRegistryControllerTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TargetServiceRepository repository;

    @Test
    void registersServiceAndDerivesDefaultUrls() throws Exception {
        mvc.perform(post("/api/services").contentType(MediaType.APPLICATION_JSON).content("""
                        {"name": "orders", "baseUrl": "http://orders.internal:8081/"}
                        """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.baseUrl").value("http://orders.internal:8081"))
                .andExpect(jsonPath("$.openApiUrl").value("http://orders.internal:8081/v3/api-docs"))
                .andExpect(jsonPath("$.actuatorUrl").value("http://orders.internal:8081/actuator"))
                .andExpect(jsonPath("$.createdAt").exists());

        mvc.perform(get("/api/services"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name", hasItem("orders")));
    }

    @Test
    void rejectsInvalidRegistration() throws Exception {
        mvc.perform(post("/api/services").contentType(MediaType.APPLICATION_JSON).content("""
                        {"name": "", "baseUrl": "not-a-url"}
                        """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.name").exists())
                .andExpect(jsonPath("$.errors.baseUrl").exists());
    }

    @Test
    void demoPresetComesFromConfiguration() throws Exception {
        mvc.perform(get("/api/services/demo-preset"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("target-victim-service"))
                .andExpect(jsonPath("$.baseUrl").value("http://victim:8081"))
                .andExpect(jsonPath("$.openApiUrl").value("http://victim:8081/v3/api-docs"))
                .andExpect(jsonPath("$.actuatorUrl").value("http://victim:9081/actuator"));
    }

    @Test
    void unknownServiceEndpointsIs404() throws Exception {
        mvc.perform(get("/api/services/999999/endpoints"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Target service 999999 not found"));
    }

    @Test
    void discoversEndpointsOfRegisteredService() throws Exception {
        byte[] spec = TestFixtures.victimOpenApi().getBytes(StandardCharsets.UTF_8);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v3/api-docs", exchange -> {
            exchange.sendResponseHeaders(200, spec.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(spec);
            }
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            TargetService saved = repository.save(TargetService.builder()
                    .name("fake-victim").baseUrl(base).openApiUrl(base + "/v3/api-docs").build());

            mvc.perform(get("/api/services/{id}/endpoints", saved.getId()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(2))
                    .andExpect(jsonPath("$[0].method").value("POST"))
                    .andExpect(jsonPath("$[0].path").value("/api/orders"))
                    .andExpect(jsonPath("$[1].schemaJson").doesNotExist());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void unreachableTargetIs502() throws Exception {
        TargetService saved = repository.save(TargetService.builder()
                .name("dead").baseUrl("http://127.0.0.1:1").openApiUrl("http://127.0.0.1:1/v3/api-docs").build());

        mvc.perform(get("/api/services/{id}/endpoints", saved.getId()))
                .andExpect(status().isBadGateway());
    }

    @Test
    void corsAllowsAnyOriginByDefault() throws Exception {
        // Browser preflight from the Vite dev server (ALLOWED_ORIGINS defaults to "*").
        mvc.perform(options("/api/chaos/run")
                        .header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "content-type"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"));
    }
}
