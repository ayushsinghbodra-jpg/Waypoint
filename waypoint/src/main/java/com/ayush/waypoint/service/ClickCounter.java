package com.ayush.waypoint.service;

import com.ayush.waypoint.config.ConfigProperty;
import com.ayush.waypoint.repository.LinkStatsRepository;
import com.ayush.waypoint.repository.ShortUrlRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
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
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
    private final Counter flushFailures;
    private final ObservationRegistry observations;
    private final RedisAvailability availability;
    private final LinkStatsRepository stats;

    public ClickCounter(StringRedisTemplate redis, ShortUrlRepository repository,
                        PlatformTransactionManager transactionManager, ConfigProperty config, MeterRegistry registry,
                        ObservationRegistry observations, RedisAvailability availability, LinkStatsRepository stats) {
        this.stats = stats;
        this.observations = observations;
        this.availability = availability;
        this.redis = redis;
        this.repository = repository;
        this.transactions = new TransactionTemplate(transactionManager);
        this.buffered = config.getClicks().isBuffered();
        this.flushedClicks = Counter.builder("waypoint.clicks.flushed")
                .description("Clicks written from the Redis buffer to the database").register(registry);
        this.flushFailures = Counter.builder("waypoint.clicks.flush.failures")
                .description("Scheduled click flushes that failed (they are retried on the next run)").register(registry);
        this.fallbacks = Counter.builder("waypoint.clicks.fallback")
                .description("Clicks written straight to the database because Redis was unavailable").register(registry);
    }

    /** Records one click for a link. Never throws because of Redis. */
    public void record(long linkId) {
        if (!buffered) {
            recordDirect(linkId);
            return;
        }
        if (!availability.allow()) {
            fallbacks.increment();
            recordDirect(linkId);
            return;
        }
        try {
            redis.opsForHash().increment(PENDING, field(linkId, today()), 1L);
            availability.success();
        } catch (DataAccessException e) {
            availability.failure();
            fallbacks.increment();
            log.debug("Click buffer unavailable, writing straight to the database: {}", e.getMessage());
            recordDirect(linkId);
        }
    }

    /** Writes a click straight to the database: the total and today's count, in one transaction. */
    private void recordDirect(long linkId) {
        LocalDate day = today();
        transactions.executeWithoutResult(status -> {
            repository.incrementCount(linkId);
            stats.addDaily(linkId, day, 1);
        });
    }

    /** Buffer field: {@code <linkId>:<yyyyMMdd>} (UTC day of the click). Older entries are just {@code <linkId>}. */
    static String field(long linkId, LocalDate day) {
        return linkId + ":" + day.format(DateTimeFormatter.BASIC_ISO_DATE);
    }

    private static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    /** Clicks recorded but not yet flushed to the database (0 if Redis cannot be read). */
    public long pending(long linkId) {
        return pendingByDay(linkId).values().stream().mapToLong(Long::longValue).sum();
    }

    /** Unflushed clicks for a link, by UTC day (today and yesterday: anything older has long been flushed). */
    public Map<LocalDate, Long> pendingByDay(long linkId) {
        Map<LocalDate, Long> byDay = new LinkedHashMap<>();
        if (!availability.allow()) {
            return byDay;
        }
        LocalDate today = today();
        LocalDate yesterday = today.minusDays(1);
        try {
            List<Object> values = redis.opsForHash().multiGet(PENDING,
                    List.of(field(linkId, yesterday), field(linkId, today), Long.toString(linkId)));
            availability.success();
            addPending(byDay, yesterday, values.get(0));
            addPending(byDay, today, values.get(1));
            addPending(byDay, today, values.get(2));         // entries written before days were tracked
        } catch (DataAccessException e) {
            availability.failure();
        }
        return byDay;
    }

    private static void addPending(Map<LocalDate, Long> byDay, LocalDate day, Object value) {
        if (value == null) {
            return;
        }
        try {
            byDay.merge(day, Long.parseLong(value.toString()), Long::sum);
        } catch (NumberFormatException ignored) {
            // a malformed entry is not worth failing a stats request for
        }
    }

    @Scheduled(fixedDelayString = "${short-server.clicks.flush-interval:PT5S}",
            initialDelayString = "${short-server.clicks.flush-interval:PT5S}")
    void scheduledFlush() {
        try {
            flush();
        } catch (RuntimeException e) {
            flushFailures.increment();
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
        Observation observation = Observation.createNotStarted("waypoint.clicks.flush", observations).start();
        try (Observation.Scope ignored = observation.openScope()) {
            long applied = doFlush();
            observation.highCardinalityKeyValue("clicks.applied", Long.toString(applied));
            return applied;
        } catch (RuntimeException e) {
            observation.error(e);
            throw e;
        } finally {
            observation.stop();
        }
    }

    private long doFlush() {
        if (!availability.allow()) {
            return 0L; // Redis is known to be down; the buffer is retried once it is back
        }
        String token = UUID.randomUUID().toString();
        Boolean locked;
        try {
            locked = redis.opsForValue().setIfAbsent(LOCK, token, LOCK_TTL);
            availability.success(); // this first call is what reports the half-open probe's result
        } catch (DataAccessException e) {
            availability.failure();
            throw e;
        }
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
                    String[] parts = e.getKey().toString().split(":", 2);
                    long linkId = Long.parseLong(parts[0]);
                    LocalDate day = parts.length == 2
                            ? LocalDate.parse(parts[1], DateTimeFormatter.BASIC_ISO_DATE) : today();
                    // 0 rows updated means the link was deleted meanwhile; its clicks are simply dropped
                    repository.addClicks(linkId, clicks);
                    stats.addDaily(linkId, day, clicks);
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
