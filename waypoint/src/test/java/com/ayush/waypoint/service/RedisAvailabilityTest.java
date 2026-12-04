package com.ayush.waypoint.service;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class RedisAvailabilityTest {

    private final AtomicLong now = new AtomicLong(1_000_000_000L);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final RedisAvailability availability = new RedisAvailability(registry, now::get);

    private void advanceSeconds(long s) {
        now.addAndGet(s * 1_000_000_000L);
    }

    @Test
    void startsClosedAndAllowsEveryone() {
        assertThat(availability.allow()).isTrue();
        assertThat(availability.allow()).isTrue();
        assertThat(availability.isOpen()).isFalse();
    }

    @Test
    void afterAFailureNobodyMayUseRedisUntilTheOpenPeriodEnds() {
        availability.failure();

        assertThat(availability.isOpen()).isTrue();
        assertThat(availability.allow()).isFalse();
        advanceSeconds(4);
        assertThat(availability.allow()).isFalse();
    }

    @Test
    void afterTheOpenPeriodExactlyOneCallerIsLetThroughAsAProbe() {
        availability.failure();
        advanceSeconds(6);

        assertThat(availability.allow()).as("the probe").isTrue();
        assertThat(availability.allow()).as("everyone else waits for the probe's result").isFalse();
        assertThat(availability.allow()).isFalse();
    }

    @Test
    void aSuccessfulProbeClosesTheCircuit() {
        availability.failure();
        advanceSeconds(6);
        availability.allow();

        availability.success();

        assertThat(availability.isOpen()).isFalse();
        assertThat(availability.allow()).isTrue();
        assertThat(availability.allow()).isTrue();
    }

    @Test
    void aFailedProbeReopensTheCircuitForAnotherFullPeriod() {
        availability.failure();
        advanceSeconds(6);
        availability.allow();

        availability.failure();

        assertThat(availability.allow()).isFalse();
        advanceSeconds(4);
        assertThat(availability.allow()).isFalse();
        advanceSeconds(2);
        assertThat(availability.allow()).as("a new probe").isTrue();
    }

    @Test
    void exposesItsStateAsAGaugeForDashboardsAndAlerts() {
        assertThat(registry.get("waypoint.redis.circuit.open").gauge().value()).isZero();
        availability.failure();
        assertThat(registry.get("waypoint.redis.circuit.open").gauge().value()).isEqualTo(1.0);
        advanceSeconds(6);
        availability.allow();
        availability.success();
        assertThat(registry.get("waypoint.redis.circuit.open").gauge().value()).isZero();
    }

    @Test
    void failuresReportedWhileAlreadyOpenDoNotLeakTheProbeFlag() {
        availability.failure();
        availability.failure();
        advanceSeconds(6);

        assertThat(availability.allow()).isTrue();
    }
}
