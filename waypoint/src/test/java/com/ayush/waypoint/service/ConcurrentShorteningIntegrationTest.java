package com.ayush.waypoint.service;

import com.ayush.waypoint.exception.AliasTakenException;
import com.ayush.waypoint.service.ShortUrlService.CreateCommand;
import com.ayush.waypoint.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/** Races that must resolve cleanly: concurrent creates, a contested alias, a contested one-time link. */
class ConcurrentShorteningIntegrationTest extends AbstractIntegrationTest {

    private static final int THREADS = 16;

    @Autowired
    private ShortUrlService shortUrlService;

    /** Runs {@code task} on THREADS threads released at the same instant; returns results, exceptions as values. */
    private <T> List<Object> race(Supplier<T> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CyclicBarrier startTogether = new CyclicBarrier(THREADS);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                futures.add(pool.submit(() -> {
                    startTogether.await(10, TimeUnit.SECONDS);
                    return task.get();
                }));
            }
            List<Object> outcomes = new ArrayList<>();
            for (Future<T> future : futures) {
                try {
                    outcomes.add(future.get(30, TimeUnit.SECONDS));
                } catch (ExecutionException e) {
                    outcomes.add(e.getCause());
                }
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void parallelCreatesOfTheSameUrlAllSucceedWithDistinctCodes() throws Exception {
        List<Object> outcomes = race(() ->
                shortUrlService.create(new CreateCommand("https://example.com/concurrent", null, null, false, null)).getCode());

        assertThat(outcomes).allMatch(o -> o instanceof String);
        assertThat(outcomes).doesNotHaveDuplicates().hasSize(THREADS);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM short_url", Long.class)).isEqualTo((long) THREADS);
    }

    @Test
    void parallelCreatesOfTheSameAliasHaveExactlyOneWinner() throws Exception {
        List<Object> outcomes = race(() ->
                shortUrlService.create(new CreateCommand("https://example.com/alias-race", "contested", null, false, null)).getCode());

        assertThat(outcomes.stream().filter(o -> o instanceof String)).hasSize(1);
        assertThat(outcomes.stream().filter(o -> o instanceof AliasTakenException)).hasSize(THREADS - 1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM short_url WHERE code = 'contested'", Long.class)).isEqualTo(1L);
    }

    @Test
    void parallelVisitsToAOneTimeLinkLetExactlyOneThrough() throws Exception {
        shortUrlService.create(new CreateCommand("https://example.com/once", "single-use", null, true, null));

        List<Object> outcomes = race(() -> shortUrlService.resolve("single-use").status());

        assertThat(outcomes.stream().filter(o -> o == ShortUrlService.Status.FOUND)).hasSize(1);
        assertThat(outcomes.stream().filter(o -> o == ShortUrlService.Status.GONE)).hasSize(THREADS - 1);
    }
}
