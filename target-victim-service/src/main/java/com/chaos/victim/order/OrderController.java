package com.chaos.victim.order;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Order API with two deliberate production flaws for the chaos agents to find and fix.
 *
 * <p><b>Do not "fix" these by hand</b>: the simulator's Attacker agent is supposed to
 * expose them and the Healer agent is supposed to patch them.
 */
@RestController
@RequestMapping("/api/orders")
public class OrderController {

    /**
     * FLAW #1 — unbounded cache.
     *
     * <p>ConcurrentHashMap is thread-safe (lock striping / CAS per bin), so concurrent
     * writes never corrupt it, but nothing ever removes entries. Every distinct orderId
     * keeps its whole payload strongly reachable from this singleton bean (which lives as long as the app),
     * so GC can never reclaim it. High-cardinality IDs make the heap grow without bound
     * until the JVM throws OutOfMemoryError.
     */
    private final Map<String, Object> orderCache = new ConcurrentHashMap<>();

    @PostMapping
    public ResponseEntity<OrderResponse> createOrder(@RequestBody OrderRequest request) {
        String paymentStatus = verifyPaymentWithDownstreamProvider(request);

        OrderResponse order = new OrderResponse(
                request.orderId(),
                request.customerEmail(),
                request.items(),
                request.totalAmount(),
                paymentStatus,
                Instant.now());

        // Stores the raw request AND the response under different keys: twice the
        // retained memory per order, never evicted.
        orderCache.put(request.orderId(), order);
        orderCache.put("raw:" + request.orderId(), request);

        return ResponseEntity.status(HttpStatus.CREATED).body(order);
    }

    @GetMapping("/{id}")
    public ResponseEntity<OrderResponse> getOrder(@PathVariable("id") String id) {
        Object cached = orderCache.get(id);
        if (cached instanceof OrderResponse order) { // Java 16+ pattern matching for instanceof
            return ResponseEntity.ok(order);
        }
        return ResponseEntity.notFound().build();
    }

    /**
     * FLAW #2 — slow downstream call with no timeout or circuit breaker.
     *
     * <p>Spring MVC runs each request on a Tomcat worker thread from a fixed-size pool
     * (server.tomcat.threads.max). Thread.sleep blocks that worker for the full 400 ms.
     * With N concurrent requests and a pool of M threads, once N &gt; M the extra requests
     * wait in the accept queue: throughput caps at roughly M / 0.4s requests per second,
     * latency climbs, and callers start timing out. If the real provider hung, every
     * worker would block forever because there is no timeout and no breaker to fail fast.
     */
    private String verifyPaymentWithDownstreamProvider(OrderRequest request) {
        try {
            Thread.sleep(400);
        } catch (InterruptedException e) {
            // Restore the interrupt flag so the container can still shut this thread down.
            Thread.currentThread().interrupt();
            return "UNKNOWN";
        }
        return "APPROVED";
    }
}
