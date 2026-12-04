package com.ayush.waypoint.service;

import com.ayush.waypoint.config.ConfigProperty;
import com.ayush.waypoint.domain.ShortUrl;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Redis cache of resolved links, keyed by code. A cached entry never outlives
 * the link's own expiry, and one-time links are never cached (each visit must
 * hit the database so the single use can be claimed atomically).
 *
 * <p>Redis is an optimisation, not a dependency: if it is unreachable every
 * method degrades to "cache miss / no-op" and the caller falls back to the
 * database. Value layout: {@code id|expiresAtEpochMillis(0 = never)|url}.
 */
@Component
public class LinkCache {

    private static final Logger log = LoggerFactory.getLogger(LinkCache.class);
    private static final String PREFIX = "link:";

    public record Cached(long id, String url, Instant expiresAt) {
    }

    /** Result of a cache lookup: a cached link, a remembered "does not exist", or nothing known. */
    public record Lookup(Kind kind, Cached cached) {
        public enum Kind { HIT, KNOWN_MISSING, MISS }

        public static Lookup hit(Cached cached) {
            return new Lookup(Kind.HIT, cached);
        }

        public static Lookup knownMissing() {
            return new Lookup(Kind.KNOWN_MISSING, null);
        }

        public static Lookup miss() {
            return new Lookup(Kind.MISS, null);
        }
    }

    private static final String MISSING = "-";
    /** Entries get +/-10% on their TTL so a batch of links cached together does not expire together. */
    private static final double JITTER = 0.10;

    private final StringRedisTemplate redis;
    private final Duration baseTtl;
    private final Duration negativeTtl;
    private final Counter negativeHits;
    private final Counter hits;
    private final Counter misses;
    private final Counter errors;
    private final Counter bypassed;
    private final RedisAvailability availability;

    public LinkCache(StringRedisTemplate redis, ConfigProperty config, MeterRegistry registry, RedisAvailability availability) {
        this.redis = redis;
        this.availability = availability;
        this.bypassed = Counter.builder("waypoint.cache.lookups").tag("result", "bypassed")
                .description("Redirect target lookups by cache result").register(registry);
        this.baseTtl = config.getCache().getTtl();
        this.negativeTtl = config.getCache().getNegativeTtl();
        this.negativeHits = Counter.builder("waypoint.cache.lookups").tag("result", "negative_hit")
                .description("Redirect target lookups by cache result").register(registry);
        this.hits = Counter.builder("waypoint.cache.lookups").tag("result", "hit")
                .description("Redirect target lookups by cache result").register(registry);
        this.misses = Counter.builder("waypoint.cache.lookups").tag("result", "miss")
                .description("Redirect target lookups by cache result").register(registry);
        this.errors = Counter.builder("waypoint.cache.errors")
                .description("Redis failures while using the link cache (requests fall back to the database)")
                .register(registry);
    }

    public Lookup lookup(String code) {
        if (!availability.allow()) {
            bypassed.increment();
            return Lookup.miss();
        }
        try {
            String value = redis.opsForValue().get(PREFIX + code);
            availability.success();
            if (value == null) {
                misses.increment();
                return Lookup.miss();
            }
            if (MISSING.equals(value)) {
                negativeHits.increment();
                return Lookup.knownMissing();
            }
            Optional<Cached> parsed = parse(value);
            (parsed.isPresent() ? hits : misses).increment();
            return parsed.map(Lookup::hit).orElseGet(Lookup::miss);
        } catch (DataAccessException e) {
            availability.failure();
            errors.increment();
            misses.increment();
            log.debug("Link cache unavailable, falling back to the database: {}", e.getMessage());
            return Lookup.miss();
        }
    }

    public void put(String code, ShortUrl link) {
        if (link.isOneTime()) {
            return;
        }
        Duration ttl = ttlFor(baseTtl, link.getExpiresAt(), Instant.now(), jitterFactor());
        if (ttl.isZero() || ttl.isNegative()) {
            return;
        }
        long expires = link.getExpiresAt() == null ? 0L : link.getExpiresAt().toEpochMilli();
        write(code, link.getId() + "|" + expires + "|" + link.getUrl(), ttl);
    }

    /** Remembers that this code does not exist. Creating a link with the code evicts the marker. */
    public void putMissing(String code) {
        write(code, MISSING, withJitter(negativeTtl, jitterFactor()));
    }

    private void write(String code, String value, Duration ttl) {
        if (!availability.allow()) {
            return;
        }
        try {
            redis.opsForValue().set(PREFIX + code, value, ttl);
            availability.success();
        } catch (DataAccessException e) {
            availability.failure();
            errors.increment();
            log.warn("Could not write to the link cache: {}", e.getMessage());
        }
    }

    public void evict(String code) {
        if (!availability.allow()) {
            return;
        }
        try {
            redis.delete(PREFIX + code);
            availability.success();
        } catch (DataAccessException e) {
            availability.failure();
            errors.increment();
            log.warn("Could not evict from the link cache: {}", e.getMessage());
        }
    }

    private static double jitterFactor() {
        return 1.0 - JITTER + ThreadLocalRandom.current().nextDouble() * 2 * JITTER;
    }

    static Duration withJitter(Duration base, double factor) {
        return Duration.ofMillis(Math.max(1, Math.round(base.toMillis() * factor)));
    }

    /**
     * How long an entry may live: the base TTL (with jitter), but never past the moment the
     * link itself expires. Negative or zero means "do not cache".
     */
    static Duration ttlFor(Duration base, Instant expiresAt, Instant now, double jitterFactor) {
        Duration jittered = withJitter(base, jitterFactor);
        if (expiresAt == null) {
            return jittered;
        }
        Duration untilExpiry = Duration.between(now, expiresAt);
        return untilExpiry.compareTo(jittered) < 0 ? untilExpiry : jittered;
    }

    private static Optional<Cached> parse(String value) {
        String[] parts = value.split("\\|", 3);
        if (parts.length != 3) {
            return Optional.empty();
        }
        try {
            long expires = Long.parseLong(parts[1]);
            return Optional.of(new Cached(Long.parseLong(parts[0]), parts[2],
                    expires == 0 ? null : Instant.ofEpochMilli(expires)));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
