package com.ayush.waypoint.filter;

import com.ayush.waypoint.service.DistributedBuckets;
import com.ayush.waypoint.support.AbstractIntegrationTest;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class DistributedRateLimitIntegrationTest extends AbstractIntegrationTest {

    private static int hit(RateLimitFilter filter, String client) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/r/abc");
        request.setRemoteAddr(client);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        return chain.getRequest() != null ? 200 : response.getStatus();
    }

    private static DistributedBuckets bucketsAt(String host, int port) {
        return new DistributedBuckets(RedisClient.create(RedisURI.create(host, port)), Duration.ofMinutes(5), new SimpleMeterRegistry());
    }

    @Test
    void twoReplicasShareOneBucketPerClient() throws Exception {
        try (DistributedBuckets a = bucketsAt(redisHost(), redisPort());
             DistributedBuckets b = bucketsAt(redisHost(), redisPort())) {
            RateLimitFilter replicaA = new RateLimitFilter("shared", 4, Duration.ofMinutes(1), new SimpleMeterRegistry(), a);
            RateLimitFilter replicaB = new RateLimitFilter("shared", 4, Duration.ofMinutes(1), new SimpleMeterRegistry(), b);

            assertThat(hit(replicaA, "198.51.100.1")).isEqualTo(200);
            assertThat(hit(replicaB, "198.51.100.1")).isEqualTo(200);
            assertThat(hit(replicaA, "198.51.100.1")).isEqualTo(200);
            assertThat(hit(replicaB, "198.51.100.1")).isEqualTo(200);
            // four requests were spread over two replicas; a purely local limiter would still allow more
            assertThat(hit(replicaA, "198.51.100.1")).isEqualTo(429);
            assertThat(hit(replicaB, "198.51.100.1")).isEqualTo(429);

            assertThat(hit(replicaB, "198.51.100.2")).as("other clients are unaffected").isEqualTo(200);
        }
    }

    @Test
    void manyThreadsHammeringOneBucketNeverStallTheCallers() throws Exception {
        // The failure chaos testing found: one client, one bucket key, hundreds of concurrent requests.
        try (DistributedBuckets shared = bucketsAt(redisHost(), redisPort())) {
            RateLimitFilter filter = new RateLimitFilter("hot", 1_000_000, Duration.ofMinutes(1), new SimpleMeterRegistry(), shared);
            int threads = 200;
            int callsEach = 100;
            java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
            java.util.concurrent.atomic.AtomicInteger rejected = new java.util.concurrent.atomic.AtomicInteger();
            try {
                long start = System.nanoTime();
                java.util.List<java.util.concurrent.Future<?>> work = new java.util.ArrayList<>();
                for (int t = 0; t < threads; t++) {
                    work.add(pool.submit(() -> {
                        for (int i = 0; i < callsEach; i++) {
                            try {
                                if (hit(filter, "198.51.100.77") != 200) {
                                    rejected.incrementAndGet();
                                }
                            } catch (Exception e) {
                                throw new RuntimeException(e);
                            }
                        }
                    }));
                }
                for (java.util.concurrent.Future<?> f : work) {
                    f.get(60, java.util.concurrent.TimeUnit.SECONDS);
                }
                long seconds = Duration.ofNanos(System.nanoTime() - start).toSeconds();
                assertThat(rejected.get()).as("limit is a million, so nothing may be rejected").isZero();
                assertThat(seconds).as("20,000 checks from 200 threads finish promptly").isLessThan(30L);
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Test
    void ifRedisIsDownTheLocalLimiterTakesOverWithoutStallingRequests() throws Exception {
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        try (DistributedBuckets dead = bucketsAt("127.0.0.1", 1)) {
            RateLimitFilter filter = new RateLimitFilter("fallback", 3, Duration.ofMinutes(1), metrics, dead);

            long start = System.nanoTime();
            int[] statuses = new int[5];
            for (int i = 0; i < statuses.length; i++) {
                statuses[i] = hit(filter, "198.51.100.9");
            }
            long elapsedMillis = Duration.ofNanos(System.nanoTime() - start).toMillis();

            assertThat(statuses).containsExactly(200, 200, 200, 429, 429);
            assertThat(elapsedMillis).as("fails fast instead of waiting on a dead Redis").isLessThan(5_000);
        }
    }
}
