package com.ayush.waypoint.service;

import com.ayush.waypoint.config.ConfigProperty;
import com.ayush.waypoint.repository.ShortUrlRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Counts redirect clicks without making the redirect wait for a database write.
 *
 * <p>Each click is a Redis {@code HINCRBY} on the {@code clicks:pending} hash. A scheduled
 * {@link #flush()} adds the batch to Postgres in one transaction:
 * <ol>
 *   <li>take a short Redis lock, so only one replica flushes at a time;</li>
 *   <li>apply any {@code clicks:flushing:*} batches left behind by a crashed flush;</li>
 *   <li>atomically {@code RENAME} the pending hash to a fresh {@code clicks:flushing:<uuid>} key
 *       (new clicks keep landing in a new pending hash), apply it, then delete it.</li>
 * </ol>
 * A batch is only deleted after its database transaction commits, so a crash can never lose
 * clicks. The price is at-least-once delivery: a crash in the instant between the commit and the
 * delete would count that one batch twice. If Redis is unreachable a click is written straight to
 * the database instead, so counting degrades rather than failing the redirect.
 */
@Component
public class ClickCounter {

    private static final Logger log = LoggerFactory.getLogger(ClickCounter.class);

    static final String PENDING = "clicks:pending";
    static final String FLUSHING_PREFIX = "clicks:flushing:";
    private static final String LOCK = "clicks:flush-lock";
    private static final Duration LOCK_TTL = Duration.ofSeconds(30);
    private static final DefaultRedisScript<Long> RELEASE_LOCK = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redis;
    private final ShortUrlRepository repository;
    private final TransactionTemplate transactions;
    private final boolean buffered;
    private final Counter flushedClicks;
    private final Counter fallbacks;

    public ClickCounter(StringRedisTemplate redis, ShortUrlRepository repository,
                        PlatformTransactionManager transactionManager, ConfigProperty config, MeterRegistry registry) {
        this.redis = redis;
        this.repository = repository;
        this.transactions = new TransactionTemplate(transactionManager);
        this.buffered = config.getClicks().isBuffered();
        this.flushedClicks = Counter.builder("waypoint.clicks.flushed")
                .description("Clicks written from the Redis buffer to the database").register(registry);
        this.fallbacks = Counter.builder("waypoint.clicks.fallback")
                .description("Clicks written straight to the database because Redis was unavailable").register(registry);
    }

    /** Records one click for a link. Never throws because of Redis. */
    public void record(long linkId) {
        if (!buffered) {
            repository.incrementCount(linkId);
            return;
        }
        try {
            redis.opsForHash().increment(PENDING, Long.toString(linkId), 1L);
        } catch (DataAccessException e) {
            fallbacks.increment();
            log.warn("Click buffer unavailable, writing straight to the database: {}", e.getMessage());
            repository.incrementCount(linkId);
        }
    }

    /** Clicks recorded but not yet flushed to the database (0 if Redis cannot be read). */
    public long pending(long linkId) {
        try {
            Object value = redis.opsForHash().get(PENDING, Long.toString(linkId));
            return value == null ? 0L : Long.parseLong(value.toString());
        } catch (DataAccessException | NumberFormatException e) {
            return 0L;
        }
    }

    @Scheduled(fixedDelayString = "${short-server.clicks.flush-interval:PT5S}",
            initialDelayString = "${short-server.clicks.flush-interval:PT5S}")
    void scheduledFlush() {
        try {
            flush();
        } catch (RuntimeException e) {
            log.warn("Click flush failed; it will be retried on the next run: {}", e.getMessage());
        }
    }

    @PreDestroy
    void flushOnShutdown() {
        try {
            flush();
        } catch (RuntimeException e) {
            log.warn("Final click flush failed: {}", e.getMessage());
        }
    }

    /** Moves buffered clicks into the database. Returns how many clicks were applied. */
    public long flush() {
        String token = UUID.randomUUID().toString();
        Boolean locked = redis.opsForValue().setIfAbsent(LOCK, token, LOCK_TTL);
        if (!Boolean.TRUE.equals(locked)) {
            return 0L; // another replica is flushing
        }
        try {
            long applied = 0;
            for (String orphan : orphanedBatches()) {
                applied += applyAndDelete(orphan);
            }
            if (Boolean.TRUE.equals(redis.hasKey(PENDING))) {
                String batch = FLUSHING_PREFIX + UUID.randomUUID();
                redis.rename(PENDING, batch);
                applied += applyAndDelete(batch);
            }
            return applied;
        } finally {
            redis.execute(RELEASE_LOCK, List.of(LOCK), token);
        }
    }

    private List<String> orphanedBatches() {
        List<String> keys = new ArrayList<>();
        try (Cursor<String> cursor = redis.scan(ScanOptions.scanOptions().match(FLUSHING_PREFIX + "*").count(100).build())) {
            cursor.forEachRemaining(keys::add);
        }
        return keys;
    }

    private long applyAndDelete(String batchKey) {
        Map<Object, Object> entries = redis.opsForHash().entries(batchKey);
        long total = 0;
        if (!entries.isEmpty()) {
            total = transactions.execute(status -> {
                long sum = 0;
                for (Map.Entry<Object, Object> e : entries.entrySet()) {
                    long clicks = Long.parseLong(e.getValue().toString());
                    // 0 rows updated means the link was deleted meanwhile; its clicks are simply dropped
                    repository.addClicks(Long.parseLong(e.getKey().toString()), clicks);
                    sum += clicks;
                }
                return sum;
            });
        }
        redis.delete(batchKey); // only after the transaction committed
        flushedClicks.increment(total);
        return total;
    }
}
