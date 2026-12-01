package com.ayush.waypoint.controller;

import com.ayush.waypoint.support.AbstractIntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CachingBehaviourIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private MeterRegistry registry;

    private double lookups(String result) {
        var counter = registry.find("waypoint.cache.lookups").tag("result", result).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void aMissingCodeIsRememberedSoRepeatedMissesSkipTheDatabase() throws Exception {
        double before = lookups("negative_hit");

        mvc.perform(get("/r/never-created").with(freshClient())).andExpect(status().isNotFound());
        assertThat(redis.opsForValue().get("link:never-created")).isEqualTo("-");
        Long ttl = redis.getExpire("link:never-created");
        assertThat(ttl).as("negative entries are short-lived (about 60s +/-10%)").isBetween(50L, 67L);

        mvc.perform(get("/r/never-created").with(freshClient())).andExpect(status().isNotFound());
        mvc.perform(get("/r/never-created").with(freshClient())).andExpect(status().isNotFound());

        assertThat(lookups("negative_hit") - before).isEqualTo(2.0);
    }

    @Test
    void creatingAnAliasClearsAnEarlierRememberedMiss() throws Exception {
        mvc.perform(get("/r/soon-taken").with(freshClient())).andExpect(status().isNotFound()); // remembers the miss
        assertThat(redis.hasKey("link:soon-taken")).isTrue();

        mvc.perform(post("/api/shorturl").with(freshClient()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com/now-exists\",\"alias\":\"soon-taken\"}"))
                .andExpect(status().isCreated());

        mvc.perform(get("/r/soon-taken").with(freshClient()))
                .andExpect(status().isTemporaryRedirect())
                .andExpect(header().string("Location", "https://example.com/now-exists"));
    }

    @Test
    void cachedLinkTtlsAreJitteredAroundTwentyFourHours() throws Exception {
        long min = Long.MAX_VALUE;
        long max = Long.MIN_VALUE;
        for (int i = 0; i < 25; i++) {
            mvc.perform(post("/api/shorturl").with(freshClient()).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"url\":\"https://example.com/ttl\",\"alias\":\"ttl-link-" + i + "\"}"));
            mvc.perform(get("/r/ttl-link-" + i).with(freshClient()));
            long ttl = redis.getExpire("link:ttl-link-" + i);
            min = Math.min(min, ttl);
            max = Math.max(max, ttl);
        }

        long day = 24 * 3600;
        assertThat(min).isGreaterThanOrEqualTo((long) (day * 0.9) - 5);
        assertThat(max).isLessThanOrEqualTo((long) (day * 1.1) + 5);
        assertThat(max - min).as("entries are spread out, not all equal").isGreaterThan(60);
    }
}
