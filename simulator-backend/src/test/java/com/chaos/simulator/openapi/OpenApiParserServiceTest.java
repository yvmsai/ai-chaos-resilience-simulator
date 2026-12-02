package com.chaos.simulator.openapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import com.chaos.simulator.TestFixtures;
import com.chaos.simulator.config.SimulatorProperties;
import com.sun.net.httpserver.HttpServer;

class OpenApiParserServiceTest {

    private OpenApiParserService parser;
    private HttpServer server;

    @BeforeEach
    void setUp() {
        SimulatorProperties props = new SimulatorProperties(
                new SimulatorProperties.DemoVictim("http://localhost:8081", null),
                new SimulatorProperties.OpenApi(Duration.ofSeconds(1), Duration.ofSeconds(2)),
                new SimulatorProperties.Cors(List.of()));
        parser = new OpenApiParserService(RestClient.builder(), props);
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void parsesRealVictimSpecWithFullyResolvedSchemas() {
        List<EndpointSpec> endpoints = parser.parse(TestFixtures.victimOpenApi());

        assertThat(endpoints).extracting(EndpointSpec::method, EndpointSpec::path)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("POST", "/api/orders"),
                        org.assertj.core.groups.Tuple.tuple("GET", "/api/orders/{id}"));

        EndpointSpec post = endpoints.get(0);
        assertThat(post.schemaJson())
                .contains("\"orderId\"", "\"customerEmail\"", "\"items\"", "\"totalAmount\"")
                .contains("\"sku\"", "\"quantity\"", "\"unitPrice\"") // nested OrderItem was inlined
                .doesNotContain("$ref");

        EndpointSpec get = endpoints.get(1);
        assertThat(get.schemaJson()).isNull();
    }

    @Test
    void resolvesRefsInOpenApi30Specs() {
        String spec = """
                openapi: 3.0.3
                info: {title: t, version: '1'}
                paths:
                  /widgets:
                    put:
                      requestBody:
                        content:
                          application/json:
                            schema: {$ref: '#/components/schemas/Widget'}
                      responses: {'200': {description: ok}}
                    delete:
                      responses: {'204': {description: gone}}
                components:
                  schemas:
                    Widget:
                      type: object
                      properties:
                        color: {type: string}
                """;

        List<EndpointSpec> endpoints = parser.parse(spec);

        assertThat(endpoints).extracting(EndpointSpec::method).containsExactly("PUT", "DELETE");
        assertThat(endpoints.get(0).schemaJson()).contains("\"color\"").doesNotContain("$ref");
    }

    @Test
    void rejectsNonOpenApiContent() {
        assertThatThrownBy(() -> parser.parse("<html>not a spec</html>"))
                .isInstanceOf(OpenApiParseException.class);
    }

    @Test
    void fetchesSpecOverHttp() throws IOException {
        byte[] body = TestFixtures.victimOpenApi().getBytes(StandardCharsets.UTF_8);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v3/api-docs", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();

        List<EndpointSpec> endpoints = parser.fetchEndpoints(
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v3/api-docs");

        assertThat(endpoints).hasSize(2);
    }

    @Test
    void unreachableTargetBecomesParseException() {
        assertThatThrownBy(() -> parser.fetchEndpoints("http://127.0.0.1:1/v3/api-docs"))
                .isInstanceOf(OpenApiParseException.class)
                .hasMessageContaining("Could not fetch");
    }

}
