package com.ayush.waypoint.service;

import io.github.bucket4j.Bucket;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.redis.lettuce.cas.LettuceBasedProxyManager;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.SocketOptions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;

/**
 * Token buckets that live in Redis, so a rate limit holds across every replica.
 *
 * <p>Redis is allowed to be slow or down: calls use short timeouts and commands fail fast while
 * disconnected. After a failure this object reports "unavailable" for {@link #RETRY_AFTER}, so
 * callers fall back to their local limiter instead of stalling every request, then tries again.
 * The connection is opened lazily, so the application starts even if Redis is not up yet.
 */
public class DistributedBuckets implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(DistributedBuckets.class);
    static final Duration RETRY_AFTER = Duration.ofSeconds(10);

    private final RedisClient client;
    private final Duration keyExpiry;
    private volatile ProxyManager<byte[]> manager;
    private volatile long unavailableUntilNanos;

    public DistributedBuckets(RedisClient client, Duration keyExpiry) {
        this.client = client;
        this.keyExpiry = keyExpiry;
        client.setOptions(ClientOptions.builder()
                .socketOptions(SocketOptions.builder().connectTimeout(Duration.ofMillis(500)).build())
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .build());
        client.setDefaultTimeout(Duration.ofMillis(300));
    }

    /** The Redis-backed bucket for {@code key}, or empty if Redis is currently considered unavailable. */
    public Optional<Bucket> bucket(String key, BucketConfiguration configuration) {
        if (System.nanoTime() < unavailableUntilNanos) {
            return Optional.empty();
        }
        try {
            ProxyManager<byte[]> m = manager;
            if (m == null) {
                m = connect();
            }
            return Optional.of(m.builder().build(key.getBytes(StandardCharsets.UTF_8), () -> configuration));
        } catch (RuntimeException e) {
            reportFailure(e);
            return Optional.empty();
        }
    }

    /** Call when a bucket operation failed; pauses use of Redis for a while. */
    public void reportFailure(Exception cause) {
        unavailableUntilNanos = System.nanoTime() + RETRY_AFTER.toNanos();
        log.warn("Distributed rate limiting unavailable, using local limits for {}s: {}",
                RETRY_AFTER.toSeconds(), cause.getMessage());
    }

    private synchronized ProxyManager<byte[]> connect() {
        if (manager == null) {
            manager = LettuceBasedProxyManager.builderFor(client)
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
