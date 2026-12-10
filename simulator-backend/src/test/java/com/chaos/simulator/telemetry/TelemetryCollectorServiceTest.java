package com.chaos.simulator.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import com.chaos.simulator.FakeVictim;
import com.chaos.simulator.config.SimulatorProperties;

class TelemetryCollectorServiceTest {

    private final TelemetryCollectorService collector = new TelemetryCollectorService(RestClient.builder(),
            new SimulatorProperties(null,
                    new SimulatorProperties.OpenApi(Duration.ofSeconds(1), Duration.ofSeconds(2)),
                    new SimulatorProperties.Cors(List.of())));

    @Test
    void readsHealthAndHeapAndComputesTheSpike() throws Exception {
        try (FakeVictim victim = new FakeVictim()) {
            TelemetrySnapshot before = collector.snapshot(victim.baseUrl() + "/actuator");
            TelemetrySnapshot after = collector.snapshot(victim.baseUrl() + "/actuator");

            assertThat(before.healthStatus()).isEqualTo("UP");
            assertThat(before.heapUsedMb()).isEqualTo(100.0);
            assertThat(after.heapUsedMb()).isEqualTo(125.0);
            TelemetryDelta delta = TelemetryDelta.between(before, after);
            assertThat(delta.heapDeltaMb()).isEqualTo(25.0);
            assertThat(delta.healthDegraded()).isFalse();
        }
    }

    @Test
    void unreachableActuatorYieldsEmptySnapshotInsteadOfThrowing() {
        TelemetrySnapshot snap = collector.snapshot("http://127.0.0.1:1/actuator");

        assertThat(snap.healthStatus()).isEqualTo(TelemetrySnapshot.UNREACHABLE);
        assertThat(snap.hasHeap()).isFalse();
        assertThat(TelemetryDelta.between(snap, snap).heapDeltaMb()).isNull();
    }
}
