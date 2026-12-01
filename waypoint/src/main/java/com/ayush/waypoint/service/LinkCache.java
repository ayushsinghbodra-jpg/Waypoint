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

    private final StringRedisTemplate redis;
    private final Duration baseTtl;
    private final Counter hits;
    private final Counter misses;
    private final Counter errors;

    public LinkCache(StringRedisTemplate redis, ConfigProperty config, MeterRegistry registry) {
        this.redis = redis;
        this.baseTtl = config.getCache().getTtl();
        this.hits = Counter.builder("waypoint.cache.lookups").tag("result", "hit")
                .description("Redirect target lookups by cache result").register(registry);
        this.misses = Counter.builder("waypoint.cache.lookups").tag("result", "miss")
                .description("Redirect target lookups by cache result").register(registry);
        this.errors = Counter.builder("waypoint.cache.errors")
                .description("Redis failures while using the link cache (requests fall back to the database)")
                .register(registry);
    }

    public Optional<Cached> get(String code) {
        try {
            String value = redis.opsForValue().get(PREFIX + code);
            if (value == null) {
                misses.increment();
                return Optional.empty();
            }
            Optional<Cached> parsed = parse(value);
            (parsed.isPresent() ? hits : misses).increment();
            return parsed;
        } catch (DataAccessException e) {
            errors.increment();
            misses.increment();
            log.warn("Link cache unavailable, falling back to the database: {}", e.getMessage());
            return Optional.empty();
        }
    }

    public void put(String code, ShortUrl link) {
        if (link.isOneTime()) {
            return;
        }
        Duration ttl = ttlFor(baseTtl, link.getExpiresAt(), Instant.now());
        if (ttl.isZero() || ttl.isNegative()) {
            return;
        }
        long expires = link.getExpiresAt() == null ? 0L : link.getExpiresAt().toEpochMilli();
        try {
            redis.opsForValue().set(PREFIX + code, link.getId() + "|" + expires + "|" + link.getUrl(), ttl);
        } catch (DataAccessException e) {
            errors.increment();
            log.warn("Could not write to the link cache: {}", e.getMessage());
        }
    }

    public void evict(String code) {
        try {
            redis.delete(PREFIX + code);
        } catch (DataAccessException e) {
            errors.increment();
            log.warn("Could not evict from the link cache: {}", e.getMessage());
        }
    }

    /** How long an entry may live: the base TTL, capped by the time left until the link expires. */
    static Duration ttlFor(Duration base, Instant expiresAt, Instant now) {
        if (expiresAt == null) {
            return base;
        }
        Duration untilExpiry = Duration.between(now, expiresAt);
        return untilExpiry.compareTo(base) < 0 ? untilExpiry : base;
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
