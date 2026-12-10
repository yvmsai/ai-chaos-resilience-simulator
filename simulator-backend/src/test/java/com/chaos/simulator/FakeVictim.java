package com.chaos.simulator;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * In-process stand-in for target-victim-service: serves the real OpenAPI spec, an orders
 * endpoint that crashes on empty bodies, and Actuator health + a heap gauge that grows
 * 25 MB per reading. Records request headers so tests can check what was sent.
 */
public final class FakeVictim implements AutoCloseable {

    private final HttpServer server;
    private final AtomicInteger heapReads = new AtomicInteger();
    public final Map<String, String> lastHeaders = new ConcurrentHashMap<>();

    public FakeVictim() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newFixedThreadPool(16));
        byte[] spec = TestFixtures.victimOpenApi().getBytes(StandardCharsets.UTF_8);
        server.createContext("/v3/api-docs", ex -> respond(ex, 200, spec));
        server.createContext("/api/orders", ex -> {
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            if (auth != null) {
                lastHeaders.put("Authorization", auth);
            }
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            int status = "GET".equals(ex.getRequestMethod()) ? 404 : body.equals("{}") ? 500 : 201;
            respond(ex, status, "{}".getBytes(StandardCharsets.UTF_8));
        });
        server.createContext("/actuator/health", ex -> respond(ex, 200, "{\"status\":\"UP\"}".getBytes(StandardCharsets.UTF_8)));
        server.createContext("/actuator/metrics/jvm.memory.used", ex -> {
            double bytes = (100 + 25.0 * heapReads.getAndIncrement()) * 1024 * 1024;
            respond(ex, 200, ("{\"name\":\"jvm.memory.used\",\"measurements\":[{\"statistic\":\"VALUE\",\"value\":"
                    + bytes + "}]}").getBytes(StandardCharsets.UTF_8));
        });
        server.start();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private static void respond(HttpExchange ex, int status, byte[] body) throws IOException {
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, body.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(body);
        }
    }
}
