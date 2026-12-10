package com.chaos.simulator.load;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.chaos.simulator.attack.AttackPayload;
import com.chaos.simulator.config.LoadProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

class ChaosLoadRunnerServiceTest {

    private HttpServer server;
    private String baseUrl;
    private final AtomicInteger inFlight = new AtomicInteger();
    private final AtomicInteger maxInFlight = new AtomicInteger();
    private final Set<String> seenIds = ConcurrentHashMap.newKeySet();

    @BeforeEach
    void startFakeTarget() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newFixedThreadPool(64)); // the target itself is not the bottleneck
        server.createContext("/slow", ex -> {
            int now = inFlight.incrementAndGet();
            maxInFlight.accumulateAndGet(now, Math::max);
            try {
                seenIds.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                sleep(100);
                respond(ex, 201, "{}");
            } finally {
                inFlight.decrementAndGet();
            }
        });
        server.createContext("/boom", ex -> respond(ex, 500, "java.lang.NullPointerException: total is null"));
        server.createContext("/bad", ex -> respond(ex, 400, "{\"error\":\"bad\"}"));
        server.createContext("/hang", ex -> {
            sleep(3000);
            respond(ex, 200, "{}");
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static ChaosLoadRunnerService runner(Duration requestTimeout, Duration burstTimeout) {
        return new ChaosLoadRunnerService(new LoadProperties(requestTimeout, Duration.ofSeconds(1), burstTimeout, 200, 1000));
    }

    @Test
    void capsInFlightRequestsAtTheConcurrencyLevelAndRunsInParallel() {
        AttackPayload slow = new AttackPayload("/slow", "POST", "{\"orderId\":\"{{UNIQUE_ID}}\"}", "VALID_UNIQUE_BURST", "r");

        LoadRunReport report = runner(Duration.ofSeconds(5), Duration.ofSeconds(30))
                .runBurst(baseUrl, List.of(slow), 5, 40);

        assertThat(report.totalRequests()).isEqualTo(40);
        assertThat(report.failedRequests()).isZero();
        assertThat(report.outcomeCounts()).containsEntry(AttackResult.Outcome.SUCCESS, 40L);
        assertThat(report.statusCodeCounts()).containsEntry(201, 40L);
        assertThat(maxInFlight.get()).isEqualTo(5);                 // never more than the pool size
        assertThat(report.wallClockMs()).isLessThan(40 * 100 / 2);  // well under the 4 s a serial run takes
        assertThat(report.p50LatencyMs()).isGreaterThanOrEqualTo(100);
        assertThat(seenIds).hasSize(40);                            // {{UNIQUE_ID}} differs per request
    }

    @Test
    void classifiesServerErrorsRejectionsAndUnreachableTargets() {
        List<AttackPayload> payloads = List.of(
                new AttackPayload("/boom", "POST", "{}", "NULL_VALUES", "r"),
                new AttackPayload("/bad", "POST", "{", "MALFORMED_JSON", "r"),
                new AttackPayload("/has space", "GET", null, "INVALID", "r"));

        LoadRunReport report = runner(Duration.ofSeconds(2), Duration.ofSeconds(30)).runBurst(baseUrl, payloads, 3, 9);

        assertThat(report.outcomeCounts())
                .containsEntry(AttackResult.Outcome.SERVER_ERROR, 3L)
                .containsEntry(AttackResult.Outcome.REJECTED, 3L)
                .containsEntry(AttackResult.Outcome.INVALID_REQUEST, 3L);
        assertThat(report.failedRequests()).isEqualTo(3);  // 4xx and invalid payloads are not target failures
        assertThat(report.rejectedRequests()).isEqualTo(3);
        assertThat(report.sampleFailures()).singleElement()
                .satisfies(f -> assertThat(f.errorMessage()).contains("NullPointerException"));
    }

    @Test
    void slowResponsesBecomeTimeouts() {
        AttackPayload hang = new AttackPayload("/hang", "GET", null, "SLOW", "r");

        LoadRunReport report = runner(Duration.ofMillis(300), Duration.ofSeconds(30)).runBurst(baseUrl, List.of(hang), 2, 2);

        assertThat(report.outcomeCounts()).containsEntry(AttackResult.Outcome.TIMEOUT, 2L);
        assertThat(report.failedRequests()).isEqualTo(2);
    }

    @Test
    void burstTimeoutStopsWaitingForHungRequests() {
        AttackPayload hang = new AttackPayload("/hang", "GET", null, "SLOW", "r");
        long start = System.nanoTime();

        LoadRunReport report = runner(Duration.ofSeconds(10), Duration.ofMillis(500)).runBurst(baseUrl, List.of(hang), 1, 3);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        assertThat(report.failedRequests()).isEqualTo(3);
    }

    @Test
    void refusedConnectionsAreFailures() {
        AttackPayload p = new AttackPayload("/x", "GET", null, "C", "r");

        LoadRunReport report = runner(Duration.ofSeconds(1), Duration.ofSeconds(10)).runBurst("http://127.0.0.1:1", List.of(p), 2, 4);

        assertThat(report.outcomeCounts()).containsEntry(AttackResult.Outcome.CONNECTION_ERROR, 4L);
    }

    @Test
    void rejectsConcurrencyAboveTheCap() {
        AttackPayload p = new AttackPayload("/x", "GET", null, "C", "r");
        assertThatThrownBy(() -> runner(Duration.ofSeconds(1), Duration.ofSeconds(1)).runBurst(baseUrl, List.of(p), 500, 10))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void percentileUsesNearestRank() {
        List<Long> sorted = List.of(10L, 20L, 30L, 40L, 50L, 60L, 70L, 80L, 90L, 100L);
        assertThat(ChaosLoadRunnerService.percentile(sorted, 50)).isEqualTo(50);
        assertThat(ChaosLoadRunnerService.percentile(sorted, 95)).isEqualTo(100);
    }

    private static void respond(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
