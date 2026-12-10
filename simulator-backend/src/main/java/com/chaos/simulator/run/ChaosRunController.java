package com.chaos.simulator.run;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Run history for the dashboard. Start runs with POST /api/chaos/run. */
@RestController
@RequestMapping("/api/chaos-runs")
public class ChaosRunController {

    private final ChaosRunService service;

    public ChaosRunController(ChaosRunService service) {
        this.service = service;
    }

    @GetMapping
    public List<ChaosRunResponse> list(@RequestParam(name = "targetServiceId", required = false) Long targetServiceId) {
        return service.list(targetServiceId);
    }

    @GetMapping("/{id}")
    public ChaosRunResponse get(@PathVariable("id") Long id) {
        return service.get(id);
    }
}
