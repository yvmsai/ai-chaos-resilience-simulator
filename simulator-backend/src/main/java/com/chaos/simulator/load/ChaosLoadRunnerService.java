package com.chaos.simulator.load;

import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.chaos.simulator.attack.AttackPayload;
import com.chaos.simulator.config.LoadProperties;

import lombok.extern.slf4j.Slf4j;

/**
 * Fires a burst of attack payloads at a target with a fixed level of concurrency and
 * measures what happens. Pure Java 17 concurrency: a fixed thread pool plus CompletableFuture.
 */
@Slf4j
@Service
public class ChaosLoadRunnerService {

    private static final int MAX_ERROR_SNIPPET = 300;
    private static final int MAX_SAMPLE_FAILURES = 10;

    private final LoadProperties properties;
    private final HttpClient httpClient;

    public ChaosLoadRunnerService(LoadProperties properties) {
        this.properties = properties;
        // One shared client: it is thread-safe and keeps a connection pool across requests.
        // HTTP/1.1 explicitly, so plain-http targets don't receive an h2c upgrade attempt.
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(properties.connectTimeout())
                .build();
    }

    /**
     * Sends {@code totalRequests} requests, cycling through {@code payloads}, with at most
     * {@code concurrencyLevel} requests in flight at once.
     */
    public LoadRunReport runBurst(String baseUrl, List<AttackPayload> payloads, int concurrencyLevel, int totalRequests) {
        return runBurst(baseUrl, payloads, concurrencyLevel, totalRequests, Map.of());
    }

    /**
     * Same as above, adding {@code extraHeaders} (e.g. Authorization) to every request.
     * Header values are never logged or included in results.
     */
    public LoadRunReport runBurst(String baseUrl, List<AttackPayload> payloads, int concurrencyLevel, int totalRequests,
                                  Map<String, String> extraHeaders) {
        if (payloads.isEmpty()) {
            throw new IllegalArgumentException("No payloads to fire");
        }
        if (concurrencyLevel < 1 || concurrencyLevel > properties.maxConcurrency()) {
            throw new IllegalArgumentException("concurrencyLevel must be between 1 and " + properties.maxConcurrency());
        }
        if (totalRequests < 1 || totalRequests > properties.maxTotalRequests()) {
            throw new IllegalArgumentException("totalRequests must be between 1 and " + properties.maxTotalRequests());
        }
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;

        // Exactly `concurrencyLevel` worker threads: that number IS the attack's concurrency.
        // Tasks beyond it wait in the pool's unbounded queue until a worker frees up.
        ExecutorService pool = Executors.newFixedThreadPool(concurrencyLevel, namedDaemonThreads());
        long started = System.nanoTime();
        try {
            List<CompletableFuture<AttackResult>> futures = new ArrayList<>(totalRequests);
            for (int i = 0; i < totalRequests; i++) {
                AttackPayload payload = payloads.get(i % payloads.size());
                // supplyAsync schedules the blocking HTTP call on OUR pool (not the common
                // ForkJoinPool) and returns immediately with a future for its result.
                futures.add(CompletableFuture.supplyAsync(() -> fire(base, payload, extraHeaders), pool));
            }

            // allOf() completes when every future has; orTimeout() (Java 9+) fails it if the
            // whole burst takes longer than the cap, so a hung target can't block us forever.
            CompletableFuture<Void> all = CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                    .orTimeout(properties.burstTimeout().toMillis(), TimeUnit.MILLISECONDS);
            try {
                all.join();
            } catch (CompletionException e) {
                if (!(e.getCause() instanceof TimeoutException)) {
                    throw e;
                }
                log.warn("Burst exceeded {}; unfinished requests are recorded as timeouts", properties.burstTimeout());
            }

            long wallClockMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            List<AttackResult> results = new ArrayList<>(totalRequests);
            for (int i = 0; i < futures.size(); i++) {
                // After allOf, finished futures return immediately. getNow(fallback) never
                // blocks: anything still running after a burst timeout gets the fallback.
                AttackPayload payload = payloads.get(i % payloads.size());
                results.add(futures.get(i).getNow(timedOut(payload, wallClockMs)));
            }
            return summarize(concurrencyLevel, results, wallClockMs);
        } finally {
            // shutdownNow interrupts any worker still blocked in an HTTP call.
            pool.shutdownNow();
        }
    }

    /** Runs on a pool thread. Never throws: every outcome becomes an AttackResult. */
    AttackResult fire(String baseUrl, AttackPayload payload, Map<String, String> extraHeaders) {
        String endpoint = replaceUniqueIds(payload.endpoint());
        String body = payload.jsonBody() == null ? null : replaceUniqueIds(payload.jsonBody());

        HttpRequest request;
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + endpoint))
                    .timeout(properties.requestTimeout());
            if (body != null) {
                builder.header("Content-Type", "application/json");
            }
            extraHeaders.forEach(builder::header);
            HttpRequest.BodyPublisher publisher = body == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body);
            request = builder.method(payload.method(), publisher).build();
        } catch (IllegalArgumentException e) {
            return result(payload, AttackResult.Outcome.INVALID_REQUEST, 0, 0, e.getMessage());
        }

        // System.nanoTime is monotonic; currentTimeMillis can jump if the wall clock is adjusted.
        long start = System.nanoTime();
        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            long latency = elapsedMs(start);
            int status = response.statusCode();
            if (status >= 500) {
                return result(payload, AttackResult.Outcome.SERVER_ERROR, status, latency, snippet(response.body()));
            }
            if (status >= 400) {
                return result(payload, AttackResult.Outcome.REJECTED, status, latency, null);
            }
            return result(payload, AttackResult.Outcome.SUCCESS, status, latency, null);
        } catch (HttpConnectTimeoutException e) {
            return result(payload, AttackResult.Outcome.CONNECTION_ERROR, 0, elapsedMs(start), "Connect timeout");
        } catch (HttpTimeoutException e) {
            return result(payload, AttackResult.Outcome.TIMEOUT, 0, elapsedMs(start),
                    "No response within " + properties.requestTimeout());
        } catch (ConnectException e) {
            return result(payload, AttackResult.Outcome.CONNECTION_ERROR, 0, elapsedMs(start), "Connection refused");
        } catch (InterruptedException e) {
            // Restore the flag so shutdownNow() can actually stop this worker.
            Thread.currentThread().interrupt();
            return result(payload, AttackResult.Outcome.TIMEOUT, 0, elapsedMs(start), "Interrupted (burst timeout)");
        } catch (Exception e) {
            return result(payload, AttackResult.Outcome.CONNECTION_ERROR, 0, elapsedMs(start),
                    e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private static LoadRunReport summarize(int concurrency, List<AttackResult> results, long wallClockMs) {
        List<Long> latencies = results.stream().map(AttackResult::latencyMs).sorted().toList();

        Map<AttackResult.Outcome, Long> outcomes = new EnumMap<>(AttackResult.Outcome.class);
        results.forEach(r -> outcomes.merge(r.outcome(), 1L, Long::sum));

        Map<Integer, Long> statuses = results.stream()
                .filter(r -> r.statusCode() > 0)
                .collect(Collectors.groupingBy(AttackResult::statusCode, TreeMap::new, Collectors.counting()));

        List<AttackResult> failures = results.stream().filter(AttackResult::failed).toList();
        return new LoadRunReport(
                concurrency,
                results.size(),
                failures.size(),
                outcomes.getOrDefault(AttackResult.Outcome.REJECTED, 0L),
                latencies.isEmpty() ? 0 : latencies.get(latencies.size() - 1),
                percentile(latencies, 50),
                percentile(latencies, 95),
                wallClockMs,
                Collections.unmodifiableMap(outcomes),
                Collections.unmodifiableMap(statuses),
                distinctSample(failures));
    }

    /** One example per (category, outcome, status), so the sample shows variety, not 10 copies. */
    private static List<AttackResult> distinctSample(List<AttackResult> failures) {
        return failures.stream()
                .collect(Collectors.toMap(
                        r -> r.attackCategory() + "|" + r.outcome() + "|" + r.statusCode(),
                        Function.identity(),
                        (first, second) -> first,
                        java.util.LinkedHashMap::new))
                .values().stream()
                .limit(MAX_SAMPLE_FAILURES)
                .toList();
    }

    static long percentile(List<Long> sorted, int pct) {
        if (sorted.isEmpty()) {
            return 0;
        }
        int index = (int) Math.ceil(pct / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(index, sorted.size() - 1)));
    }

    private static String replaceUniqueIds(String text) {
        // Each occurrence gets its own UUID, so every request creates a brand-new key.
        String result = text;
        while (result.contains(AttackPayload.UNIQUE_ID_TOKEN)) {
            result = result.replaceFirst(java.util.regex.Pattern.quote(AttackPayload.UNIQUE_ID_TOKEN),
                    "chaos-" + UUID.randomUUID());
        }
        return result;
    }

    private static AttackResult timedOut(AttackPayload p, long elapsedMs) {
        return result(p, AttackResult.Outcome.TIMEOUT, 0, elapsedMs, "Still running when the burst timeout expired");
    }

    private static AttackResult result(AttackPayload p, AttackResult.Outcome outcome, int status, long latency, String error) {
        return new AttackResult(p.endpoint(), p.method(), p.attackCategory(), outcome, status, latency, error);
    }

    private static long elapsedMs(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }

    private static String snippet(String body) {
        if (body == null) {
            return null;
        }
        return body.length() <= MAX_ERROR_SNIPPET ? body : body.substring(0, MAX_ERROR_SNIPPET) + "...";
    }

    /** Java 17 has no Thread.ofPlatform() builder (that's Java 21), so name threads by hand. */
    private static ThreadFactory namedDaemonThreads() {
        AtomicInteger counter = new AtomicInteger();
        return runnable -> {
            Thread t = new Thread(runnable, "chaos-load-" + counter.incrementAndGet());
            t.setDaemon(true); // never keeps the JVM alive on shutdown
            return t;
        };
    }
}
