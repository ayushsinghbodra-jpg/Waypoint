package com.ayush.waypoint.service;

import io.github.bucket4j.Bucket;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.distributed.proxy.ClientSideConfig;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.redis.lettuce.cas.LettuceBasedProxyManager;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.SocketOptions;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.Semaphore;

/**
 * Token buckets that live in Redis, so a rate limit holds across every replica.
 *
 * <p>Bucket4j's Redis support is a compare-and-swap loop. Found by a chaos experiment: when many threads
 * hit the <em>same</em> bucket (one client sending a lot, which is exactly who a rate limiter is for)
 * the loop conflicts and retries, latency climbs, more threads pile in, and the whole application stalls.
 * Three guards stop that:
 * <ul>
 *   <li>a <b>bulkhead</b>: at most {@link #MAX_CONCURRENT} threads use Redis for rate limiting at once; any
 *       further request is answered by its caller's local limiter immediately instead of queueing;</li>
 *   <li>a <b>request timeout</b> on every Redis operation;</li>
 *   <li>a <b>retry gate</b>: after a failure Redis is not used for {@link #RETRY_AFTER}.</li>
 * </ul>
 * The connection is opened lazily, so the application starts even if Redis is not up yet.
 */
public class DistributedBuckets implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(DistributedBuckets.class);
    static final Duration RETRY_AFTER = Duration.ofSeconds(10);
    static final int MAX_CONCURRENT = 16;
    static final Duration REQUEST_TIMEOUT = Duration.ofMillis(300);

    private final RedisClient client;
    private final Duration keyExpiry;
    private final Semaphore bulkhead = new Semaphore(MAX_CONCURRENT);
    private final Counter errors;
    private final Counter shed;
    private volatile ProxyManager<byte[]> manager;
    private volatile long unavailableUntilNanos;           // 0 = available

    public DistributedBuckets(RedisClient client, Duration keyExpiry, MeterRegistry registry) {
        this.client = client;
        this.keyExpiry = keyExpiry;
        this.errors = Counter.builder("waypoint.ratelimit.backend.errors")
                .description("Redis failures in the distributed rate limiter (the local limiter is used instead)")
                .register(registry);
        this.shed = Counter.builder("waypoint.ratelimit.shed")
                .description("Rate-limit checks answered locally because too many were already waiting on Redis")
                .register(registry);
        client.setOptions(ClientOptions.builder()
                .socketOptions(SocketOptions.builder().connectTimeout(Duration.ofMillis(500)).build())
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .build());
        client.setDefaultTimeout(REQUEST_TIMEOUT);
    }

    /**
     * Takes one token from the shared bucket for {@code key}. Empty means "use your local limiter": Redis is
     * considered unavailable, failed just now, or too many callers are already using it.
     */
    public Optional<ConsumptionProbe> tryConsume(String key, BucketConfiguration configuration) {
        long until = unavailableUntilNanos;
        if (until != 0 && System.nanoTime() - until < 0) {
            return Optional.empty();
        }
        if (!bulkhead.tryAcquire()) {
            shed.increment();
            return Optional.empty();
        }
        try {
            ProxyManager<byte[]> m = manager;
            if (m == null) {
                m = connect();
            }
            Bucket bucket = m.builder().build(key.getBytes(StandardCharsets.UTF_8), () -> configuration);
            return Optional.of(bucket.tryConsumeAndReturnRemaining(1));
        } catch (RuntimeException e) {
            errors.increment();
            unavailableUntilNanos = Math.max(1, System.nanoTime() + RETRY_AFTER.toNanos());
            log.warn("Distributed rate limiting unavailable, using local limits for {}s: {}",
                    RETRY_AFTER.toSeconds(), e.getMessage());
            return Optional.empty();
        } finally {
            bulkhead.release();
        }
    }

    private synchronized ProxyManager<byte[]> connect() {
        if (manager == null) {
            manager = LettuceBasedProxyManager.builderFor(client)
                    .withClientSideConfig(ClientSideConfig.getDefault().withRequestTimeout(REQUEST_TIMEOUT))
                    .withExpirationStrategy(ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(keyExpiry))
                    .build();
        }
        return manager;
    }

    @Override
    public void close() {
        client.shutdown();
    }
}
