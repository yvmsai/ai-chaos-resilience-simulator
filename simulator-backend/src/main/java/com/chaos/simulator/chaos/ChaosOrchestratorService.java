package com.chaos.simulator.chaos;

import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;

import com.chaos.simulator.attack.AttackPayload;
import com.chaos.simulator.attack.AttackerAgentService;
import com.chaos.simulator.defense.DefenderAgentService;
import com.chaos.simulator.defense.DefenderInput;
import com.chaos.simulator.defense.DefenseDiagnosis;
import com.chaos.simulator.domain.ChaosRun;
import com.chaos.simulator.domain.DefenseReport;
import com.chaos.simulator.domain.RunStatus;
import com.chaos.simulator.domain.Severity;
import com.chaos.simulator.domain.TargetService;
import com.chaos.simulator.events.RunEventBroker;
import com.chaos.simulator.events.RunEventType;
import com.chaos.simulator.load.ChaosLoadRunnerService;
import com.chaos.simulator.load.LoadRunReport;
import com.chaos.simulator.openapi.EndpointSpec;
import com.chaos.simulator.openapi.OpenApiParserService;
import com.chaos.simulator.registry.TargetServiceNotFoundException;
import com.chaos.simulator.repository.ChaosRunRepository;
import com.chaos.simulator.repository.DefenseReportRepository;
import com.chaos.simulator.repository.TargetServiceRepository;
import com.chaos.simulator.run.ChaosRunNotFoundException;
import com.chaos.simulator.run.ChaosRunResponse;
import com.chaos.simulator.telemetry.TelemetryCollectorService;
import com.chaos.simulator.telemetry.TelemetryDelta;
import com.chaos.simulator.telemetry.TelemetrySnapshot;

import lombok.extern.slf4j.Slf4j;

/**
 * Runs the full chaos pipeline in the background and publishes a progress event per step:
 * parse OpenAPI, Attacker agent, burst with telemetry before/after, Defender agent, persist.
 *
 * <p>Not @Transactional: a run can last minutes, and each repository save already runs in
 * its own short transaction, so no DB connection is held while requests are in flight.
 */
@Slf4j
@Service
public class ChaosOrchestratorService {

    private final TargetServiceRepository targets;
    private final ChaosRunRepository runs;
    private final DefenseReportRepository reports;
    private final OpenApiParserService openApiParser;
    private final AttackerAgentService attacker;
    private final ChaosLoadRunnerService loadRunner;
    private final TelemetryCollectorService telemetry;
    private final DefenderAgentService defender;
    private final RunEventBroker events;
    private final ThreadPoolTaskExecutor executor;
    private final String modelName;

    public ChaosOrchestratorService(TargetServiceRepository targets, ChaosRunRepository runs,
                                    DefenseReportRepository reports, OpenApiParserService openApiParser,
                                    AttackerAgentService attacker, ChaosLoadRunnerService loadRunner,
                                    TelemetryCollectorService telemetry, DefenderAgentService defender,
                                    RunEventBroker events,
                                    @Qualifier("chaosRunExecutor") ThreadPoolTaskExecutor executor,
                                    @Value("${spring.ai.openai.chat.options.model:gpt-4o-mini}") String modelName) {
        this.targets = targets;
        this.runs = runs;
        this.reports = reports;
        this.openApiParser = openApiParser;
        this.attacker = attacker;
        this.loadRunner = loadRunner;
        this.telemetry = telemetry;
        this.defender = defender;
        this.events = events;
        this.executor = executor;
        this.modelName = modelName;
    }

    /** Validates, stores a PENDING run, queues it, and returns at once with the run id. */
    public ChaosRun start(StartChaosRequest request) {
        TargetService target = targets.findById(request.serviceId())
                .orElseThrow(() -> new TargetServiceNotFoundException(request.serviceId()));

        ChaosRun run = runs.save(ChaosRun.builder()
                .targetServiceId(target.getId())
                .status(RunStatus.PENDING)
                .focusMode(request.focusMode())
                .concurrencyLevel(request.concurrencyOrDefault())
                .totalRequests(request.totalRequestsOrDefault())
                .build());
        // Open the event channel before the worker can publish, so no event is lost.
        events.open(run.getId());

        // Only the header value travels to the worker thread; it is never stored on the entity.
        Map<String, String> attackHeaders = request.hasAuthHeader()
                ? Map.of("Authorization", request.authHeader())
                : Map.of();
        long runId = run.getId();
        try {
            // execute() hands the task to the bounded pool and returns immediately; the HTTP
            // request thread is free to answer 202 while the run proceeds on "chaos-run-N".
            executor.execute(() -> execute(runId, target, request, attackHeaders));
        } catch (TaskRejectedException e) {
            fail(run, "Run queue is full");
            throw new RunQueueFullException();
        }
        return run;
    }

    /** The pipeline. Runs on a chaosRunExecutor thread; never lets an exception escape. */
    void execute(long runId, TargetService target, StartChaosRequest request, Map<String, String> attackHeaders) {
        ChaosRun run = runs.findById(runId).orElseThrow(() -> new ChaosRunNotFoundException(runId));
        run.setStatus(RunStatus.RUNNING);
        run = runs.save(run);
        try {
            events.publish(runId, RunEventType.STEP_PARSING_OPENAPI,
                    "Discovering endpoints from " + target.getOpenApiUrl(), null);
            List<EndpointSpec> endpoints = openApiParser.fetchEndpoints(target.getOpenApiUrl());

            events.publish(runId, RunEventType.STEP_ATTACKER_GENERATING,
                    "Attacker agent (" + engine(attacker.usesAi()) + ") designing " + request.focusMode()
                            + " payloads for " + endpoints.size() + " endpoints",
                    Map.of("endpoints", endpoints));
            List<AttackPayload> payloads = attacker.generatePayloads(endpoints, request.focusMode());

            TelemetrySnapshot before = telemetry.snapshot(target.getActuatorUrl());
            events.publish(runId, RunEventType.STEP_EXECUTING_SPIKE,
                    "Firing " + request.totalRequestsOrDefault() + " requests at concurrency "
                            + request.concurrencyOrDefault() + " against " + target.getBaseUrl(),
                    Map.of("payloads", payloads, "telemetryBefore", before));
            LoadRunReport report = loadRunner.runBurst(target.getBaseUrl(), payloads,
                    request.concurrencyOrDefault(), request.totalRequestsOrDefault(), attackHeaders);
            TelemetryDelta delta = TelemetryDelta.between(before, telemetry.snapshot(target.getActuatorUrl()));

            run.setTotalRequests(report.totalRequests());
            run.setFailedRequests(report.failedRequests());
            run.setPeakLatencyMs(report.peakLatencyMs());
            run.setMemoryDeltaMb(delta.heapDeltaMb() == null ? 0 : delta.heapDeltaMb());
            run = runs.save(run);

            events.publish(runId, RunEventType.STEP_DEFENDER_ANALYZING,
                    "Defender agent (" + engine(defender.usesAi()) + ") analyzing " + report.failedRequests()
                            + " failures, p95 " + report.p95LatencyMs() + " ms, heap delta "
                            + (delta.heapDeltaMb() == null ? "n/a" : delta.heapDeltaMb() + " MB"),
                    Map.of("report", report, "telemetry", delta));
            DefenseDiagnosis diagnosis = defender.diagnose(defenderInput(target, request, payloads, report, delta));

            DefenseReport saved = reports.save(DefenseReport.builder()
                    .chaosRunId(runId)
                    .rootCauseSummary(diagnosis.rootCauseSummary())
                    .severity(Severity.valueOf(diagnosis.severity()))
                    .suggestedPatchDiff(diagnosis.suggestedPatchDiff())
                    .build());

            run.setStatus(RunStatus.COMPLETED);
            run = runs.save(run);
            events.publish(runId, RunEventType.STEP_COMPLETED,
                    "Run completed: " + report.failedRequests() + "/" + report.totalRequests()
                            + " requests failed, severity " + diagnosis.severity(),
                    Map.of("run", ChaosRunResponse.from(run),
                            "defenseReport", DefenseReportResponse.from(saved),
                            "report", report,
                            "telemetry", delta));
        } catch (RuntimeException e) {
            log.warn("Chaos run {} failed: {}", runId, e.getMessage());
            fail(run, e.getMessage());
        }
    }

    public ChaosRunDetails details(long runId) {
        ChaosRun run = runs.findById(runId).orElseThrow(() -> new ChaosRunNotFoundException(runId));
        DefenseReportResponse report = reports.findByChaosRunIdOrderByCreatedAtDesc(runId).stream()
                .findFirst().map(DefenseReportResponse::from).orElse(null);
        return new ChaosRunDetails(ChaosRunResponse.from(run), report);
    }

    private void fail(ChaosRun run, String reason) {
        run.setStatus(RunStatus.FAILED);
        run.setFailureReason(reason);
        ChaosRun saved = runs.save(run);
        events.publish(saved.getId(), RunEventType.STEP_FAILED, "Run failed: " + reason,
                Map.of("run", ChaosRunResponse.from(saved)));
    }

    private static DefenderInput defenderInput(TargetService target, StartChaosRequest request,
                                               List<AttackPayload> payloads, LoadRunReport report, TelemetryDelta delta) {
        return new DefenderInput(
                target.getName(),
                request.focusMode(),
                report.concurrencyLevel(),
                report.totalRequests(),
                report.failedRequests(),
                report.rejectedRequests(),
                report.outcomeCounts(),
                report.statusCodeCounts(),
                report.p50LatencyMs(),
                report.p95LatencyMs(),
                report.peakLatencyMs(),
                delta.heapDeltaMb(),
                delta.before().heapUsedMb(),
                delta.after().heapUsedMb(),
                delta.before().healthStatus(),
                delta.after().healthStatus(),
                payloads.stream().map(AttackPayload::attackCategory).distinct().toList(),
                report.sampleFailures());
    }

    private String engine(boolean ai) {
        return ai ? "OpenAI " + modelName : "heuristic";
    }
}
