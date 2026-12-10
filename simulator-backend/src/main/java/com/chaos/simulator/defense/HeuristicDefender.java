package com.chaos.simulator.defense;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.chaos.simulator.domain.Severity;
import com.chaos.simulator.load.AttackResult;

/**
 * Rule-based Defender used when no LLM is available. Each rule maps a failure signature
 * from the evidence to a well-known remediation.
 */
@Component
public class HeuristicDefender {

    /** Heap growth across one burst above this suggests retained per-request state. */
    static final double HEAP_GROWTH_MB = 10.0;
    /** p95 above this under load suggests requests are queueing for worker threads. */
    static final long SLOW_P95_MS = 1_000;

    private static final Set<String> BAD_INPUT_CATEGORIES = Set.of(
            "MISSING_FIELDS", "NULL_VALUES", "WRONG_TYPES", "EXTREME_NUMBERS", "OVERSIZED_STRING", "MALFORMED_JSON");

    public DefenseDiagnosis diagnose(DefenderInput in) {
        List<String> causes = new ArrayList<>();
        List<String> patches = new ArrayList<>();

        Set<String> crashingInputs = new LinkedHashSet<>();
        Set<String> crashingEndpoints = new LinkedHashSet<>();
        for (AttackResult f : in.sampleFailures()) {
            if (f.outcome() == AttackResult.Outcome.SERVER_ERROR && BAD_INPUT_CATEGORIES.contains(f.attackCategory())) {
                crashingInputs.add(f.attackCategory());
                crashingEndpoints.add(f.method() + " " + f.endpoint());
            }
        }
        if (!crashingInputs.isEmpty()) {
            causes.add("Unvalidated input: " + String.join(", ", crashingInputs) + " payloads on "
                    + String.join(", ", crashingEndpoints) + " returned HTTP 500 instead of 400, so a missing or "
                    + "null field reaches code that dereferences it (for example a null map key).");
            patches.add(VALIDATION_PATCH);
        }

        if (in.count(AttackResult.Outcome.TIMEOUT) > 0 || in.p95LatencyMs() >= SLOW_P95_MS) {
            causes.add("Thread saturation: p95 latency reached " + in.p95LatencyMs() + " ms (peak " + in.peakLatencyMs()
                    + " ms) at concurrency " + in.concurrencyLevel() + ", with " + in.count(AttackResult.Outcome.TIMEOUT)
                    + " timeouts. Requests are queueing behind worker threads blocked in a slow call that has no "
                    + "timeout or circuit breaker.");
            patches.add(RESILIENCE_PATCH);
        }

        if (in.heapDeltaMb() != null && in.heapDeltaMb() >= HEAP_GROWTH_MB) {
            causes.add("Memory growth: heap rose by " + in.heapDeltaMb() + " MB during one burst of "
                    + in.totalRequests() + " requests, consistent with an unbounded in-memory cache keyed by "
                    + "client-supplied IDs.");
            patches.add(CACHE_PATCH);
        }

        if (in.healthDegraded()) {
            causes.add("Health degraded from " + in.healthBefore() + " to " + in.healthAfter() + " during the burst.");
        }

        if (causes.isEmpty()) {
            return new DefenseDiagnosis(
                    "[heuristic] No resilience failures observed: " + in.failedRequests() + " failed of "
                            + in.totalRequests() + " requests, p95 " + in.p95LatencyMs() + " ms. "
                            + "Raise concurrency or try another focus mode to probe further.",
                    severity(in).name(),
                    "# No patch needed for this run.");
        }
        return new DefenseDiagnosis("[heuristic] " + String.join(" ", causes), severity(in).name(),
                String.join("\n\n", patches));
    }

    public Severity severity(DefenderInput in) {
        double rate = in.failureRate();
        double heap = in.heapDeltaMb() == null ? 0 : in.heapDeltaMb();
        if (rate >= 0.5 || in.healthDegraded()) {
            return Severity.CRITICAL;
        }
        if (rate >= 0.2 || heap >= 50 || in.count(AttackResult.Outcome.TIMEOUT) > 0) {
            return Severity.HIGH;
        }
        if (in.failedRequests() > 0 || heap >= HEAP_GROWTH_MB || in.p95LatencyMs() >= SLOW_P95_MS) {
            return Severity.MEDIUM;
        }
        return Severity.LOW;
    }

    private static final String VALIDATION_PATCH = """
            --- a/src/main/java/com/chaos/victim/order/OrderRequest.java
            +++ b/src/main/java/com/chaos/victim/order/OrderRequest.java
            @@
            +import jakarta.validation.Valid;
            +import jakarta.validation.constraints.*;
             public record OrderRequest(
            -        String orderId,
            -        String customerEmail,
            -        List<OrderItem> items,
            -        BigDecimal totalAmount
            +        @NotBlank @Size(max = 64) String orderId,
            +        @NotBlank @Email @Size(max = 254) String customerEmail,
            +        @NotEmpty @Size(max = 100) List<@Valid OrderItem> items,
            +        @NotNull @Positive @Digits(integer = 10, fraction = 2) BigDecimal totalAmount
             ) {}

            --- a/src/main/java/com/chaos/victim/order/OrderController.java
            +++ b/src/main/java/com/chaos/victim/order/OrderController.java
            @@
            -    public ResponseEntity<OrderResponse> createOrder(@RequestBody OrderRequest request) {
            +    public ResponseEntity<OrderResponse> createOrder(@Valid @RequestBody OrderRequest request) {

            # pom.xml: add org.springframework.boot:spring-boot-starter-validation""";

    private static final String RESILIENCE_PATCH = """
            --- a/src/main/java/com/chaos/victim/order/OrderController.java
            +++ b/src/main/java/com/chaos/victim/order/OrderController.java
            @@
            +    @TimeLimiter(name = "payment")
            +    @Bulkhead(name = "payment", type = Bulkhead.Type.THREADPOOL)
            +    @CircuitBreaker(name = "payment", fallbackMethod = "paymentUnavailable")
            +    public CompletableFuture<String> verifyPayment(OrderRequest request) {
            +        return CompletableFuture.supplyAsync(() -> paymentClient.verify(request));
            +    }
            +
            +    private CompletableFuture<String> paymentUnavailable(OrderRequest request, Throwable t) {
            +        return CompletableFuture.completedFuture("PENDING_RETRY"); // fail fast, don't hold the thread
            +    }

            --- a/src/main/resources/application.yml
            +++ b/src/main/resources/application.yml
            @@
            +resilience4j:
            +  timelimiter:
            +    instances:
            +      payment:
            +        timeout-duration: 250ms
            +        cancel-running-future: true
            +  thread-pool-bulkhead:
            +    instances:
            +      payment:
            +        max-thread-pool-size: 20
            +        core-thread-pool-size: 10
            +        queue-capacity: 50
            +  circuitbreaker:
            +    instances:
            +      payment:
            +        sliding-window-size: 50
            +        failure-rate-threshold: 50
            +        slow-call-duration-threshold: 300ms
            +        slow-call-rate-threshold: 50
            +        wait-duration-in-open-state: 10s

            # pom.xml: add io.github.resilience4j:resilience4j-spring-boot3 and spring-boot-starter-aop""";

    private static final String CACHE_PATCH = """
            --- a/src/main/java/com/chaos/victim/order/OrderController.java
            +++ b/src/main/java/com/chaos/victim/order/OrderController.java
            @@
            -    private final Map<String, Object> orderCache = new ConcurrentHashMap<>();
            +    // Bounded: evicts least-recently-used entries past 10k and anything older than 10 minutes.
            +    private final Cache<String, OrderResponse> orderCache = Caffeine.newBuilder()
            +            .maximumSize(10_000)
            +            .expireAfterWrite(Duration.ofMinutes(10))
            +            .recordStats()
            +            .build();
            @@
            -        orderCache.put(request.orderId(), order);
            -        orderCache.put("raw:" + request.orderId(), request);
            +        orderCache.put(order.orderId(), order); // store only the response, not the raw payload
            @@
            -        Object cached = orderCache.get(id);
            +        OrderResponse cached = orderCache.getIfPresent(id);

            # pom.xml: add com.github.ben-manes.caffeine:caffeine""";
}
