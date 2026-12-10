package com.chaos.simulator.run;

import java.util.List;

import com.chaos.simulator.attack.AttackPayload;
import com.chaos.simulator.load.LoadRunReport;

/** Everything one run produced: the stored summary, the payloads used and the full burst report. */
public record ChaosRunResult(ChaosRunResponse run, List<AttackPayload> payloads, LoadRunReport report) {
}
