package com.ayush.waypoint.service;

import com.ayush.waypoint.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Regression test for the "shorten the same URL concurrently" race:
 * findByOriginalUrl does find-then-save, so two requests for a brand-new URL
 * can both miss and the loser hits the unique constraint.
 */
class ConcurrentShorteningIntegrationTest extends AbstractIntegrationTest {

    private static final int THREADS = 16;

    @Autowired
    private ShortUrlService shortUrlService;

    @Disabled("Known bug #1: reproduces DataIntegrityViolationException (duplicate key). Re-enabled with the fix in Phase 2.")
    @Test
    void parallelRequestsForTheSameNewUrlAllSucceedWithOneRow() throws Exception {
        String url = "https://example.com/concurrent";
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CyclicBarrier startTogether = new CyclicBarrier(THREADS);
        try {
            List<Future<Long>> futures = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                futures.add(pool.submit(() -> {
                    startTogether.await(10, TimeUnit.SECONDS);
                    return shortUrlService.findByOriginalUrl(url).getId();
                }));
            }

            List<Long> ids = new ArrayList<>();
            List<Throwable> failures = new ArrayList<>();
            for (Future<Long> future : futures) {
                try {
                    ids.add(future.get(30, TimeUnit.SECONDS));
                } catch (ExecutionException e) {
                    failures.add(e.getCause());
                }
            }

            assertThat(failures).as("requests that failed").isEmpty();
            assertThat(ids).as("every caller sees the same id").hasSize(THREADS).containsOnly(ids.getFirst());
            assertThat(jdbc.queryForObject("SELECT count(*) FROM short_url", Long.class)).isEqualTo(1L);
        } finally {
            pool.shutdownNow();
        }
    }
}
