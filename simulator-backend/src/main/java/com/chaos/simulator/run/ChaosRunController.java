package com.chaos.simulator.run;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/chaos-runs")
public class ChaosRunController {

    private final ChaosRunService service;

    public ChaosRunController(ChaosRunService service) {
        this.service = service;
    }

    /** Runs synchronously and returns when the burst finishes (seconds for 50-150 requests). */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ChaosRunResult start(@Valid @RequestBody StartChaosRunRequest request) {
        return service.execute(request);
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
