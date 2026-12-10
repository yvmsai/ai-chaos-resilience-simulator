package com.chaos.simulator.chaos;

import com.chaos.simulator.run.ChaosRunResponse;

/** A stored run plus its Defender report (null until the Defender has finished). */
public record ChaosRunDetails(ChaosRunResponse run, DefenseReportResponse defenseReport) {
}
