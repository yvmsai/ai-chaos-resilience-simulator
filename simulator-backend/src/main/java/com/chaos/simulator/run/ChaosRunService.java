package com.chaos.simulator.run;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.chaos.simulator.attack.AttackPayload;
import com.chaos.simulator.attack.AttackerAgentService;
import com.chaos.simulator.domain.ChaosRun;
import com.chaos.simulator.domain.RunStatus;
import com.chaos.simulator.domain.TargetService;
import com.chaos.simulator.load.ChaosLoadRunnerService;
import com.chaos.simulator.load.LoadRunReport;
import com.chaos.simulator.openapi.EndpointSpec;
import com.chaos.simulator.openapi.OpenApiParserService;
import com.chaos.simulator.registry.TargetServiceNotFoundException;
import com.chaos.simulator.repository.ChaosRunRepository;
import com.chaos.simulator.repository.TargetServiceRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * One chaos run: discover endpoints, let the Attacker agent design payloads, fire the burst,
 * and persist the aggregate results.
 *
 * <p>Deliberately not @Transactional: a burst can take minutes, and holding a database
 * transaction (and connection) open for that long would starve the pool. Each repository
 * save runs in its own short transaction instead.
 */
@Slf4j
@Service
public class ChaosRunService {

    private final TargetServiceRepository targets;
    private final ChaosRunRepository runs;
    private final OpenApiParserService openApiParser;
    private final AttackerAgentService attacker;
    private final ChaosLoadRunnerService loadRunner;
    private final HeapProbe heapProbe;

    public ChaosRunService(TargetServiceRepository targets, ChaosRunRepository runs,
                           OpenApiParserService openApiParser, AttackerAgentService attacker,
                           ChaosLoadRunnerService loadRunner, HeapProbe heapProbe) {
        this.targets = targets;
        this.runs = runs;
        this.openApiParser = openApiParser;
        this.attacker = attacker;
        this.loadRunner = loadRunner;
        this.heapProbe = heapProbe;
    }

    public ChaosRunResult execute(StartChaosRunRequest request) {
        TargetService target = targets.findById(request.targetServiceId())
                .orElseThrow(() -> new TargetServiceNotFoundException(request.targetServiceId()));

        ChaosRun run = runs.save(ChaosRun.builder()
                .targetServiceId(target.getId())
                .status(RunStatus.RUNNING)
                .focusMode(request.focusMode())
                .concurrencyLevel(request.concurrencyOrDefault())
                .totalRequests(request.totalRequestsOrDefault())
                .build());
        try {
            List<EndpointSpec> endpoints = openApiParser.fetchEndpoints(target.getOpenApiUrl());
            List<AttackPayload> payloads = attacker.generatePayloads(endpoints, request.focusMode());

            Optional<Double> heapBefore = heapProbe.heapUsedMb(target.getActuatorUrl());
            LoadRunReport report = loadRunner.runBurst(target.getBaseUrl(), payloads,
                    request.concurrencyOrDefault(), request.totalRequestsOrDefault());
            Optional<Double> heapAfter = heapProbe.heapUsedMb(target.getActuatorUrl());

            run.setStatus(RunStatus.COMPLETED);
            run.setTotalRequests(report.totalRequests());
            run.setFailedRequests(report.failedRequests());
            run.setPeakLatencyMs(report.peakLatencyMs());
            if (heapBefore.isPresent() && heapAfter.isPresent()) {
                run.setMemoryDeltaMb(Math.round((heapAfter.get() - heapBefore.get()) * 10) / 10.0);
            }
            run = runs.save(run);
            return new ChaosRunResult(ChaosRunResponse.from(run), payloads, report);
        } catch (RuntimeException e) {
            log.warn("Chaos run {} failed: {}", run.getId(), e.getMessage());
            run.setStatus(RunStatus.FAILED);
            runs.save(run);
            throw e;
        }
    }

    public List<ChaosRunResponse> list(Long targetServiceId) {
        List<ChaosRun> found = targetServiceId == null
                ? runs.findAll(org.springframework.data.domain.Sort.by("createdAt").descending())
                : runs.findByTargetServiceIdOrderByCreatedAtDesc(targetServiceId);
        return found.stream().map(ChaosRunResponse::from).toList();
    }

    public ChaosRunResponse get(Long id) {
        return runs.findById(id).map(ChaosRunResponse::from).orElseThrow(() -> new ChaosRunNotFoundException(id));
    }
}
