package com.chaos.simulator.chaos;

import java.time.Instant;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.chaos.simulator.domain.ChaosRun;
import com.chaos.simulator.domain.RunStatus;
import com.chaos.simulator.events.RunEvent;
import com.chaos.simulator.events.RunEventBroker;
import com.chaos.simulator.events.RunEventType;
import com.chaos.simulator.run.ChaosRunNotFoundException;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/chaos")
public class ChaosController {

    private final ChaosOrchestratorService orchestrator;
    private final RunEventBroker events;

    public ChaosController(ChaosOrchestratorService orchestrator, RunEventBroker events) {
        this.orchestrator = orchestrator;
        this.events = events;
    }

    /** 202 Accepted: the run was queued, not finished. Follow streamUrl for progress. */
    @PostMapping("/run")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public StartChaosResponse run(@Valid @RequestBody StartChaosRequest request) {
        ChaosRun run = orchestrator.start(request);
        return new StartChaosResponse(run.getId(), run.getStatus(),
                "/api/chaos/stream/" + run.getId(), "/api/chaos/runs/" + run.getId());
    }

    /**
     * Server-Sent Events stream for one run. Returning an SseEmitter makes Spring MVC start
     * Servlet async processing: the Tomcat thread is released at once while the response
     * stays open, and the orchestrator's worker thread writes events into it as they happen.
     */
    @GetMapping(path = "/stream/{runId}", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> stream(@PathVariable("runId") long runId) {
        SseEmitter live = events.subscribe(runId);
        if (live != null) {
            return ResponseEntity.ok(live);
        }
        // The broker has dropped this run's history (finished long ago, or the app restarted):
        // answer from the database with a single terminal event.
        ChaosRunDetails details;
        try {
            details = orchestrator.details(runId);
        } catch (ChaosRunNotFoundException e) {
            return ResponseEntity.notFound().build();
        }
        RunStatus status = details.run().status();
        RunEventType type = status == RunStatus.COMPLETED ? RunEventType.STEP_COMPLETED : RunEventType.STEP_FAILED;
        String message = switch (status) {
            case COMPLETED -> "Run completed";
            case FAILED -> "Run failed: " + details.run().failureReason();
            case PENDING, RUNNING -> "Run progress is no longer available (the simulator restarted mid-run)";
        };
        return ResponseEntity.ok(events.replayFinished(
                new RunEvent(runId, 1, type, message, Instant.now(), Map.of("details", details))));
    }

    @GetMapping("/runs/{runId}")
    public ChaosRunDetails details(@PathVariable("runId") long runId) {
        return orchestrator.details(runId);
    }
}
