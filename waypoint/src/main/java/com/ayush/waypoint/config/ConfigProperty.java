package com.ayush.waypoint.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
@ConfigurationProperties(prefix = "short-server")
public class ConfigProperty {
    private String baseUrl;
    private String hashIdSalt;
    private final RateLimit rateLimit = new RateLimit();
    private final Cache cache = new Cache();
    private final Clicks clicks = new Clicks();

    public String getHashIdSalt() {
        return hashIdSalt;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public void setHashIdSalt(String hashIdSalt) {
        this.hashIdSalt = hashIdSalt;
    }

    /** Public short URL for a code, e.g. http://host/r/abc. */
    public String shortUrlFor(String code) {
        return baseUrl + "r/" + code;
    }

    public Clicks getClicks() {
        return clicks;
    }

    /** How redirect clicks are counted. */
    public static class Clicks {
        /**
         * true: buffer clicks in Redis and flush them to Postgres in batches (redirects never wait on a
         * database write). false: one synchronous UPDATE per redirect (the original behaviour).
         */
        private boolean buffered = true;

        public boolean isBuffered() {
            return buffered;
        }

        public void setBuffered(boolean buffered) {
            this.buffered = buffered;
        }
    }

    public Cache getCache() {
        return cache;
    }

    public static class Cache {
        /** Upper bound for how long a resolved link stays in Redis (it never outlives the link's own expiry). */
        private Duration ttl = Duration.ofHours(24);

        /** How long "this code does not exist" is remembered, so repeated misses stop reaching the database. */
        private Duration negativeTtl = Duration.ofSeconds(60);

        public Duration getTtl() {
            return ttl;
        }

        public void setTtl(Duration ttl) {
            this.ttl = ttl;
        }

        public Duration getNegativeTtl() {
            return negativeTtl;
        }

        public void setNegativeTtl(Duration negativeTtl) {
            this.negativeTtl = negativeTtl;
        }
    }

    public RateLimit getRateLimit() {
        return rateLimit;
    }

    /** Per-client limits. Creating links is cheap to abuse, so it is far stricter than following them. */
    public static class RateLimit {
        /** Changing things: creating, editing, deleting links; registering owners. */
        private final Limit api = new Limit(30, Duration.ofMinutes(1));
        /** Reading through the API and the website: stats, the dashboard. */
        private final Limit read = new Limit(300, Duration.ofMinutes(1));
        /** Logging in and registering: strict, to make password guessing slow. */
        private final Limit auth = new Limit(10, Duration.ofMinutes(1));
        private final Limit redirect = new Limit(120, Duration.ofMinutes(1));

        /** Share the counters through Redis so limits hold across replicas (falls back to local if Redis is down). */
        private boolean distributed = true;

        public boolean isDistributed() {
            return distributed;
        }

        public void setDistributed(boolean distributed) {
            this.distributed = distributed;
        }

        public Limit getApi() {
            return api;
        }

        public Limit getRead() {
            return read;
        }

        public Limit getAuth() {
            return auth;
        }

        public Limit getRedirect() {
            return redirect;
        }
    }

    public static class Limit {
        private int capacity;
        private Duration window;

        public Limit(int capacity, Duration window) {
            this.capacity = capacity;
            this.window = window;
        }

        public int getCapacity() {
            return capacity;
        }

        public void setCapacity(int capacity) {
            this.capacity = capacity;
        }

        public Duration getWindow() {
            return window;
        }

        public void setWindow(Duration window) {
            this.window = window;
        }
    }
}
