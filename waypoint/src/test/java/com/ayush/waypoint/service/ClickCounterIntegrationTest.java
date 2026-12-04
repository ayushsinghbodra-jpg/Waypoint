package com.ayush.waypoint.service;

import com.ayush.waypoint.config.ConfigProperty;
import com.ayush.waypoint.repository.ShortUrlRepository;
import com.ayush.waypoint.service.ShortUrlService.CreateCommand;
import com.ayush.waypoint.support.AbstractIntegrationTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;

class ClickCounterIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private ClickCounter clickCounter;
    @Autowired
    private ShortUrlService shortUrlService;
    @Autowired
    private ShortUrlRepository repository;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private com.ayush.waypoint.repository.LinkStatsRepository stats;

    private static SimpleMeterRegistry registryFor() {
        return new SimpleMeterRegistry();
    }

    private long newLink() {
        return shortUrlService.create(new CreateCommand("https://example.com/clicks", null, null, false, null)).getId();
    }

    private long dbCount(long id) {
        return jdbc.queryForObject("SELECT count FROM short_url WHERE id = ?", Long.class, id);
    }

    @Test
    void clicksAreBufferedInRedisUntilAFlush() {
        long id = newLink();

        for (int i = 0; i < 5; i++) {
            clickCounter.record(id);
        }

        assertThat(dbCount(id)).as("nothing written to the database yet").isZero();
        assertThat(clickCounter.pending(id)).isEqualTo(5);
    }

    @Test
    void aFlushMovesTheBatchToTheDatabaseExactlyOnce() {
        long id = newLink();
        for (int i = 0; i < 5; i++) {
            clickCounter.record(id);
        }

        assertThat(clickCounter.flush()).isEqualTo(5);
        assertThat(clickCounter.flush()).as("second flush finds nothing").isZero();

        assertThat(dbCount(id)).isEqualTo(5);
        assertThat(clickCounter.pending(id)).isZero();
        assertThat(redis.keys("clicks:*")).isEmpty();
    }

    @Test
    void clicksArrivingAfterAFlushAreCountedInTheNextOne() {
        long id = newLink();
        clickCounter.record(id);
        clickCounter.flush();
        clickCounter.record(id);
        clickCounter.record(id);

        assertThat(clickCounter.flush()).isEqualTo(2);
        assertThat(dbCount(id)).isEqualTo(3);
    }

    @Test
    void aBatchLeftBehindByACrashedFlushIsRecovered() {
        long id = newLink();
        // what a flush leaves behind if it dies after RENAME but before the database commit
        redis.opsForHash().increment(ClickCounter.FLUSHING_PREFIX + "crashed", Long.toString(id), 3L);

        assertThat(clickCounter.flush()).isEqualTo(3);

        assertThat(dbCount(id)).isEqualTo(3);
        assertThat(redis.hasKey(ClickCounter.FLUSHING_PREFIX + "crashed")).isFalse();
    }

    @Test
    void clicksForADeletedLinkAreDroppedWithoutBreakingTheFlush() {
        long gone = newLink();
        long kept = newLink();
        jdbc.update("DELETE FROM short_url WHERE id = ?", gone);
        clickCounter.record(gone);
        clickCounter.record(kept);

        clickCounter.flush();

        assertThat(dbCount(kept)).isEqualTo(1);
        assertThat(redis.keys("clicks:*")).isEmpty();
    }

    @Test
    void concurrentRecordersAndFlushersLoseAndDoubleCountNothing() throws Exception {
        long id = newLink();
        int recorders = 8;
        int clicksEach = 250;
        ExecutorService pool = Executors.newFixedThreadPool(recorders + 2);
        try {
            List<Future<?>> work = new ArrayList<>();
            for (int i = 0; i < recorders; i++) {
                work.add(pool.submit(() -> {
                    for (int c = 0; c < clicksEach; c++) {
                        clickCounter.record(id);
                    }
                }));
            }
            // two "replicas" flushing continuously while clicks arrive
            for (int i = 0; i < 2; i++) {
                work.add(pool.submit(() -> {
                    for (int f = 0; f < 40; f++) {
                        clickCounter.flush();
                    }
                }));
            }
            for (Future<?> f : work) {
                f.get(60, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        clickCounter.flush();

        assertThat(dbCount(id)).isEqualTo((long) recorders * clicksEach);
        assertThat(redis.keys("clicks:*")).isEmpty();
    }

    @Test
    void ifRedisIsDownClicksGoStraightToTheDatabase() {
        long id = newLink();
        LettuceConnectionFactory deadRedis = new LettuceConnectionFactory("127.0.0.1", 1);
        deadRedis.afterPropertiesSet();
        try {
            StringRedisTemplate broken = new StringRedisTemplate(deadRedis);
            SimpleMeterRegistry registry = new SimpleMeterRegistry();
            ClickCounter degraded = new ClickCounter(broken, repository, transactionManager, new ConfigProperty(), registry, io.micrometer.observation.ObservationRegistry.NOOP, new RedisAvailability(registryFor()), stats);

            degraded.record(id);
            degraded.record(id);

            assertThat(dbCount(id)).isEqualTo(2);
            assertThat(registry.get("waypoint.clicks.fallback").counter().count()).isEqualTo(2.0);
        } finally {
            deadRedis.destroy();
        }
    }

    @Test
    void aFailingFlushIsCountedOnceThenSkippedWhileTheCircuitIsOpen() {
        LettuceConnectionFactory deadRedis = new LettuceConnectionFactory("127.0.0.1", 1);
        deadRedis.afterPropertiesSet();
        try {
            SimpleMeterRegistry registry = new SimpleMeterRegistry();
            RedisAvailability availability = new RedisAvailability(registry);
            ClickCounter degraded = new ClickCounter(new StringRedisTemplate(deadRedis), repository,
                    transactionManager, new ConfigProperty(), registry, io.micrometer.observation.ObservationRegistry.NOOP, availability, stats);

            degraded.scheduledFlush(); // the probe: fails, opens the circuit
            degraded.scheduledFlush(); // skipped: Redis is known to be down, nothing to retry yet
            degraded.scheduledFlush();

            assertThat(registry.get("waypoint.clicks.flush.failures").counter().count()).isEqualTo(1.0);
            assertThat(availability.isOpen()).isTrue();
        } finally {
            deadRedis.destroy();
        }
    }

    @Test
    void unbufferedModeWritesEachClickStraightToTheDatabase() {
        long id = newLink();
        ConfigProperty config = new ConfigProperty();
        config.getClicks().setBuffered(false);
        ClickCounter direct = new ClickCounter(redis, repository, transactionManager, config, new SimpleMeterRegistry(), io.micrometer.observation.ObservationRegistry.NOOP, new RedisAvailability(registryFor()), stats);

        direct.record(id);
        direct.record(id);

        assertThat(dbCount(id)).isEqualTo(2);
        assertThat(redis.keys("clicks:*")).isEmpty();
    }
}
