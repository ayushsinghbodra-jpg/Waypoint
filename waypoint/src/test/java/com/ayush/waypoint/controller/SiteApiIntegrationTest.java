package com.ayush.waypoint.controller;

import com.ayush.waypoint.service.RedisAvailability;
import com.ayush.waypoint.support.AbstractWebTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Alias availability, the public status feed, browser security headers, and the split rate limits. */
class SiteApiIntegrationTest extends AbstractWebTest {

    @Autowired
    private RedisAvailability redisAvailability;

    @Test
    void aFreeAliasIsAvailable() throws Exception {
        mvc.perform(get("/api/aliases/fresh-name").with(freshClient()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.response.available").value(true))
                .andExpect(jsonPath("$.response.reason").doesNotExist());
    }

    @Test
    void takenReservedAndMalformedAliasesAreNotAvailableAndSayWhy() throws Exception {
        createLink(null, "{\"url\":\"https://example.com/t\",\"alias\":\"taken-alias\"}");

        mvc.perform(get("/api/aliases/taken-alias").with(freshClient()))
                .andExpect(jsonPath("$.response.available").value(false)).andExpect(jsonPath("$.response.reason").value("Alias is already taken"));
        mvc.perform(get("/api/aliases/admin").with(freshClient()))
                .andExpect(jsonPath("$.response.available").value(false)).andExpect(jsonPath("$.response.reason").value("Alias is reserved"));
        mvc.perform(get("/api/aliases/ab").with(freshClient()))
                .andExpect(jsonPath("$.response.available").value(false));
    }

    @Test
    void statusReportsUpAndTheChecks() throws Exception {
        mvc.perform(get("/api/status").with(freshClient()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.response.status").value("UP"))
                .andExpect(jsonPath("$.response.checks.database").value("up"))
                .andExpect(jsonPath("$.response.checks.redis").value("up"))
                .andExpect(jsonPath("$.response.uptimeSeconds").isNumber())
                .andExpect(jsonPath("$.response.version").isString());
    }

    @Test
    void statusSaysDegradedWhileRedisIsBypassed() throws Exception {
        redisAvailability.failure();
        try {
            mvc.perform(get("/api/status").with(freshClient()))
                    .andExpect(jsonPath("$.response.status").value("DEGRADED"))
                    .andExpect(jsonPath("$.response.checks.redis").value("degraded"))
                    .andExpect(jsonPath("$.response.checks.database").value("up"));
        } finally {
            redisAvailability.success();
        }
    }

    @Test
    void everyResponseCarriesTheBrowserSecurityHeaders() throws Exception {
        mvc.perform(get("/api/status").with(freshClient()))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("Content-Security-Policy", org.hamcrest.Matchers.containsString("script-src 'self'")))
                .andExpect(header().string("Content-Security-Policy", org.hamcrest.Matchers.containsString("frame-ancestors 'none'")));
    }

    @Test
    void theSwaggerUiGetsTheHeadersButNotTheContentSecurityPolicy() throws Exception {
        mvc.perform(get("/v3/api-docs").with(freshClient()))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().doesNotExist("Content-Security-Policy"));
    }

    @Test
    void readingIsNotCountedAgainstTheWriteLimit() throws Exception {
        // the write limit is 30 per minute; 60 reads from one client must all pass
        for (int i = 0; i < 60; i++) {
            mvc.perform(get("/api/status").with(r -> { r.setRemoteAddr("198.51.100.90"); return r; })).andExpect(status().isOk());
        }
    }

    @Test
    void writingIsLimitedPerClient() throws Exception {
        int ok = 0;
        int limited = 0;
        for (int i = 0; i < 35; i++) {
            int status = mvc.perform(post("/api/shorturl").with(r -> { r.setRemoteAddr("198.51.100.91"); return r; })
                    .contentType(MediaType.APPLICATION_JSON).content("{\"url\":\"https://example.com/w\"}")).andReturn().getResponse().getStatus();
            if (status == 201) ok++;
            if (status == 429) limited++;
        }
        assertThat(ok).isEqualTo(30);
        assertThat(limited).isEqualTo(5);
    }
}
