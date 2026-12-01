package com.ayush.waypoint.filter;

import com.ayush.waypoint.utils.ApiUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.Refill;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Per-client token-bucket rate limiter.
 *
 * <p>Clients are identified by {@link HttpServletRequest#getRemoteAddr()} and
 * nothing else; this filter never reads {@code X-Forwarded-For} itself, so a
 * caller cannot pick their own bucket by sending a header. When Waypoint runs
 * behind a reverse proxy, enable Tomcat's RemoteIpValve
 * ({@code server.forward-headers-strategy=native}) and list the proxies in
 * {@code server.tomcat.remoteip.internal-proxies}: the container then rewrites
 * the remote address, but only for requests that really come from a trusted proxy.
 */
public class RateLimitFilter extends HttpFilter {

    private static final Duration IDLE_EVICTION_THRESHOLD = Duration.ofMinutes(10);
    private static final Duration SWEEP_INTERVAL = Duration.ofMinutes(5);

    private final int capacity;
    private final Duration window;
    private final Counter rejected;

    // Map holds our own wrapper (BucketEntry), NOT a raw Bucket — BucketEntry
    // does not implement the Bucket interface, it just carries one plus a
    // last-access timestamp for idle eviction.
    private final ConcurrentHashMap<String, BucketEntry> buckets = new ConcurrentHashMap<>();
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AtomicLong lastSweepTime = new AtomicLong(System.currentTimeMillis());

    public RateLimitFilter(int capacity, Duration window) {
        this("unnamed", capacity, window, new SimpleMeterRegistry());
    }

    public RateLimitFilter(String name, int capacity, Duration window, MeterRegistry registry) {
        if (capacity < 1 || window.isZero() || window.isNegative()) {
            throw new IllegalArgumentException("capacity and window must be positive");
        }
        this.capacity = capacity;
        this.window = window;
        this.rejected = Counter.builder("waypoint.ratelimit.rejected")
                .description("Requests rejected with 429 by the rate limiter")
                .tag("limiter", name)
                .register(registry);
    }

    @Override
    protected void doFilter(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {

        maybeSweepStaleBuckets();

        BucketEntry entry = buckets.computeIfAbsent(request.getRemoteAddr(), k -> new BucketEntry(newBucket()));
        entry.touch();

        ConsumptionProbe probe = entry.bucket.tryConsumeAndReturnRemaining(1);
        if (probe.isConsumed()) {
            chain.doFilter(request, response);
            return;
        }

        rejected.increment();
        long retryAfterSeconds = Math.max(1, TimeUnit.NANOSECONDS.toSeconds(probe.getNanosToWaitForRefill()) + 1);
        writeRateLimitResponse(response, retryAfterSeconds);
    }

    private Bucket newBucket() {
        Bandwidth limit = Bandwidth.classic(capacity, Refill.greedy(capacity, window));
        return Bucket.builder().addLimit(limit).build();
    }

    private void writeRateLimitResponse(HttpServletResponse response, long retryAfterSeconds) throws IOException {
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");

        ApiUtils.ApiResult<Void> body = ApiUtils.error(
                "Rate limit exceeded. Please try again later.",
                HttpStatus.TOO_MANY_REQUESTS
        );

        response.getWriter().write(objectMapper.writeValueAsString(body));
        response.getWriter().flush();
    }

    /**
     * Evicts buckets untouched for longer than IDLE_EVICTION_THRESHOLD, at
     * most once per SWEEP_INTERVAL. This runs inline on request threads
     * rather than a background scheduler, but only actually does work every
     * few minutes, not on every request.
     */
    private void maybeSweepStaleBuckets() {
        long now = System.currentTimeMillis();
        long lastSweep = lastSweepTime.get();

        if (now - lastSweep < SWEEP_INTERVAL.toMillis()) {
            return;
        }
        if (!lastSweepTime.compareAndSet(lastSweep, now)) {
            return; // another thread already claimed this sweep
        }

        Instant cutoff = Instant.now().minus(IDLE_EVICTION_THRESHOLD);
        buckets.entrySet().removeIf(e -> e.getValue().lastAccess.get().isBefore(cutoff));
    }

    /** Wraps a Bucket with a last-access timestamp for idle eviction. */
    private static final class BucketEntry {
        final Bucket bucket;
        final AtomicReference<Instant> lastAccess = new AtomicReference<>(Instant.now());

        BucketEntry(Bucket bucket) {
            this.bucket = bucket;
        }

        void touch() {
            lastAccess.set(Instant.now());
        }
    }
}
