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

    public RateLimit getRateLimit() {
        return rateLimit;
    }

    /** Per-client limits. Creating links is cheap to abuse, so it is far stricter than following them. */
    public static class RateLimit {
        private final Limit api = new Limit(10, Duration.ofMinutes(1));
        private final Limit redirect = new Limit(120, Duration.ofMinutes(1));

        public Limit getApi() {
            return api;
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
