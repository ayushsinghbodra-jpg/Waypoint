package com.ayush.waypoint.service;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/**
 * A circuit breaker for Redis.
 *
 * <p>Found by a chaos experiment: when Redis stops answering, every request that touches it waits for the
 * client timeout, request threads pile up, and the whole application (health checks included) freezes.
 * Bounded timeouts reduce the wait; this removes it. After a failure the circuit is <em>open</em> for
 * {@link #OPEN_FOR}: callers skip Redis entirely (and use the database), costing nothing. Then it is
 * <em>half-open</em>: exactly one caller is let through as a probe. If the probe succeeds the circuit closes;
 * if it fails the circuit opens again.
 */
@Component
public class RedisAvailability {

    private static final Logger log = LoggerFactory.getLogger(RedisAvailability.class);
    static final Duration OPEN_FOR = Duration.ofSeconds(5);

    private final LongSupplier nanoClock;
    private volatile long openUntil;                       // 0 = closed; otherwise nanoTime when the probe is allowed
    private final AtomicBoolean probing = new AtomicBoolean();

    @Autowired
    public RedisAvailability(MeterRegistry registry) {
        this(registry, System::nanoTime);
    }

    RedisAvailability(MeterRegistry registry, LongSupplier nanoClock) {
        this.nanoClock = nanoClock;
        Gauge.builder("waypoint.redis.circuit.open", this, a -> a.isOpen() ? 1 : 0)
                .description("1 while the Redis circuit breaker is open and requests skip Redis").register(registry);
    }

    /** May the caller use Redis right now? Callers that get true MUST report {@link #success()} or {@link #failure()}. */
    public boolean allow() {
        long until = openUntil;
        if (until == 0) {
            return true;
        }
        if (nanoClock.getAsLong() - until < 0) {
            return false;                                  // open: skip Redis
        }
        return probing.compareAndSet(false, true);         // half-open: one probe at a time
    }

    public void success() {
        if (openUntil != 0) {
            log.info("Redis is answering again; closing the circuit");
            openUntil = 0;
        }
        probing.set(false);
    }

    public void failure() {
        long until = nanoClock.getAsLong() + OPEN_FOR.toNanos();
        boolean wasClosed = openUntil == 0;
        openUntil = until == 0 ? 1 : until;
        probing.set(false);
        if (wasClosed) {
            log.warn("Redis failed; skipping Redis for {}s and serving from the database", OPEN_FOR.toSeconds());
        }
    }

    public boolean isOpen() {
        return openUntil != 0;
    }
}
