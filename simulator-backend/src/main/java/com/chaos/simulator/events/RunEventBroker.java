package com.chaos.simulator.events;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

/**
 * Fans run events out to every SSE subscriber of that run, and replays past events to
 * late subscribers so a client that connects after the run started still sees every step.
 *
 * <p>Thread model: events are published from the orchestrator's worker thread while
 * subscriptions arrive on Tomcat request threads, so all shared state is concurrent.
 */
@Slf4j
@Component
public class RunEventBroker {

    private final Map<Long, RunChannel> channels = new ConcurrentHashMap<>();
    private final ScheduledExecutorService janitor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "sse-channel-janitor");
        t.setDaemon(true);
        return t;
    });
    private final Duration emitterTimeout;
    private final Duration retention;

    public RunEventBroker(@Value("${simulator.sse.emitter-timeout:15m}") Duration emitterTimeout,
                          @Value("${simulator.sse.retention:10m}") Duration retention) {
        this.emitterTimeout = emitterTimeout;
        this.retention = retention;
    }

    /** Called when a run is created, before any event can be published. */
    public void open(long runId) {
        channels.computeIfAbsent(runId, id -> new RunChannel());
    }

    public boolean isOpen(long runId) {
        return channels.containsKey(runId);
    }

    public void publish(long runId, RunEventType type, String message, Object data) {
        RunChannel channel = channels.computeIfAbsent(runId, id -> new RunChannel());
        RunEvent event;
        List<SseEmitter> targets;
        // Appending to history and snapshotting subscribers under one lock means a subscriber
        // that joins concurrently gets this event exactly once: via replay or via live send.
        synchronized (channel) {
            event = new RunEvent(runId, channel.history.size() + 1L, type, message, Instant.now(), data);
            channel.history.add(event);
            if (type.isTerminal()) {
                channel.finished = true;
            }
            targets = List.copyOf(channel.emitters);
        }
        for (SseEmitter emitter : targets) {
            send(channel, emitter, event);
            if (type.isTerminal()) {
                emitter.complete(); // ends the chunked HTTP response cleanly
            }
        }
        if (type.isTerminal()) {
            // Keep the history around for late viewers, then free it.
            janitor.schedule(() -> channels.remove(runId), retention.toMillis(), TimeUnit.MILLISECONDS);
        }
    }

    /**
     * Creates an emitter for {@code runId}, replays the run's history into it, and keeps it
     * subscribed for live events. Returns null if the broker knows nothing about the run.
     */
    public SseEmitter subscribe(long runId) {
        RunChannel channel = channels.get(runId);
        if (channel == null) {
            return null;
        }
        SseEmitter emitter = new SseEmitter(emitterTimeout.toMillis());
        // These callbacks run on container threads when the client disconnects, the timeout
        // fires or a write fails: always unsubscribe so closed tabs don't leak emitters.
        emitter.onCompletion(() -> channel.emitters.remove(emitter));
        emitter.onTimeout(() -> {
            channel.emitters.remove(emitter);
            emitter.complete();
        });
        emitter.onError(e -> channel.emitters.remove(emitter));

        boolean finished;
        // Replay inside the lock: a concurrent publish() must wait, so this subscriber can't
        // receive a live event before the history that precedes it (events stay in order).
        // Publishing is single-threaded per run, so the lock is held only briefly.
        synchronized (channel) {
            for (RunEvent event : channel.history) {
                send(channel, emitter, event);
            }
            finished = channel.finished;
            if (!finished) {
                channel.emitters.add(emitter);
            }
        }
        if (finished) {
            emitter.complete();
        }
        return emitter;
    }

    /** One-shot stream for a run the broker no longer holds (e.g. after a restart). */
    public SseEmitter replayFinished(RunEvent finalEvent) {
        SseEmitter emitter = new SseEmitter(emitterTimeout.toMillis());
        try {
            emitter.send(frame(finalEvent));
            emitter.complete();
        } catch (IOException e) {
            emitter.completeWithError(e);
        }
        return emitter;
    }

    private void send(RunChannel channel, SseEmitter emitter, RunEvent event) {
        try {
            emitter.send(frame(event));
        } catch (IOException | IllegalStateException e) {
            // IOException: client went away. IllegalStateException: emitter already completed.
            channel.emitters.remove(emitter);
            log.debug("Dropping SSE subscriber for run {}: {}", event.runId(), e.getMessage());
        }
    }

    /** Builds the SSE frame: "id:<seq>\nevent:<TYPE>\ndata:<json>\n\n". */
    private static SseEmitter.SseEventBuilder frame(RunEvent event) {
        return SseEmitter.event()
                .id(Long.toString(event.sequence()))
                .name(event.type().name())
                .data(event, MediaType.APPLICATION_JSON);
    }

    @PreDestroy
    void shutdown() {
        janitor.shutdownNow();
        channels.values().forEach(c -> c.emitters.forEach(SseEmitter::complete));
    }

    private static final class RunChannel {
        /** Guarded by synchronized(this). */
        final List<RunEvent> history = new ArrayList<>();
        /** Copy-on-write: iteration during send never sees concurrent-modification errors. */
        final List<SseEmitter> emitters = new CopyOnWriteArrayList<>();
        /** Guarded by synchronized(this). */
        boolean finished;
    }
}
