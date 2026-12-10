package com.chaos.simulator.run;

import java.util.List;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import com.chaos.simulator.domain.ChaosRun;
import com.chaos.simulator.repository.ChaosRunRepository;

/** Read-side queries over stored chaos runs. Runs are started by ChaosOrchestratorService. */
@Service
public class ChaosRunService {

    private final ChaosRunRepository runs;

    public ChaosRunService(ChaosRunRepository runs) {
        this.runs = runs;
    }

    public List<ChaosRunResponse> list(Long targetServiceId) {
        List<ChaosRun> found = targetServiceId == null
                ? runs.findAll(Sort.by("createdAt").descending())
                : runs.findByTargetServiceIdOrderByCreatedAtDesc(targetServiceId);
        return found.stream().map(ChaosRunResponse::from).toList();
    }

    public ChaosRunResponse get(Long id) {
        return runs.findById(id).map(ChaosRunResponse::from).orElseThrow(() -> new ChaosRunNotFoundException(id));
    }
}
