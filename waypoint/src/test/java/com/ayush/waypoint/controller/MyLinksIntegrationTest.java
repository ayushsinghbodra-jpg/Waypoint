package com.ayush.waypoint.controller;

import com.ayush.waypoint.support.AbstractWebTest;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MyLinksIntegrationTest extends AbstractWebTest {

    private String link(String token, String url, String alias) throws Exception {
        return createLink(token, "{\"url\":\"" + url + "\"" + (alias == null ? "" : ",\"alias\":\"" + alias + "\"") + "}");
    }

    @Test
    void theListShowsOnlyMyLinksNewestFirst() throws Exception {
        String alice = register("Alice", "alice@example.com");
        String bob = register("Bob", "bob@example.com");
        link(alice, "https://example.com/first", "alice-one");
        link(alice, "https://example.com/second", "alice-two");
        link(bob, "https://example.com/bobs", "bobs-link");
        link(null, "https://example.com/anonymous", "nobodys");

        mvc.perform(get("/api/me/links").with(freshClient()).with(loggedIn(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.response.totalItems").value(2))
                .andExpect(jsonPath("$.response.items[0].code").value("alice-two"))
                .andExpect(jsonPath("$.response.items[1].code").value("alice-one"))
                .andExpect(jsonPath("$.response.items[0].shortUrl").value("http://localhost:8080/r/alice-two"))
                .andExpect(jsonPath("$.response.items[0].status").value("active"));
    }

    @Test
    void listingRequiresLogin() throws Exception {
        mvc.perform(get("/api/me/links").with(freshClient())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me/summary").with(freshClient())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me/clicks").with(freshClient())).andExpect(status().isUnauthorized());
    }

    @Test
    void searchMatchesCodeOrUrlAndTreatsPercentSignsLiterally() throws Exception {
        String token = register("Searcher", "search@example.com");
        link(token, "https://example.com/recipes/pasta", "dinner");
        link(token, "https://example.com/news", "daily-news");
        link(token, "https://example.com/100%25-real", "pct");

        assertThat(titles(token, "dinner")).containsExactly("dinner");                       // by code
        assertThat(titles(token, "RECIPES")).containsExactly("dinner");                      // by URL, any case
        assertThat(titles(token, "daily")).containsExactly("daily-news");
        assertThat(titles(token, "%")).as("a lone % is a literal character, not a wildcard").containsExactly("pct");
        assertThat(titles(token, "zzz-nothing")).isEmpty();
    }

    private java.util.List<String> titles(String token, String q) throws Exception {
        String body = json(mvc.perform(get("/api/me/links").param("q", q).with(freshClient()).with(loggedIn(token)))
                .andExpect(status().isOk()).andReturn());
        return JsonPath.read(body, "$.response.items[*].code");
    }

    @Test
    void paginationSplitsTheListAndReportsTotals() throws Exception {
        String token = register("Pager", "pager@example.com");
        for (int i = 1; i <= 5; i++) {
            link(token, "https://example.com/page/" + i, "page-link-" + i);
        }

        mvc.perform(get("/api/me/links?size=2&page=0").with(freshClient()).with(loggedIn(token)))
                .andExpect(jsonPath("$.response.items.length()").value(2))
                .andExpect(jsonPath("$.response.totalItems").value(5))
                .andExpect(jsonPath("$.response.totalPages").value(3))
                .andExpect(jsonPath("$.response.items[0].code").value("page-link-5"));
        mvc.perform(get("/api/me/links?size=2&page=2").with(freshClient()).with(loggedIn(token)))
                .andExpect(jsonPath("$.response.items.length()").value(1))
                .andExpect(jsonPath("$.response.items[0].code").value("page-link-1"));
        mvc.perform(get("/api/me/links?size=100000").with(freshClient()).with(loggedIn(token)))
                .andExpect(jsonPath("$.response.size").value(50));
    }

    private static String statusOf(String body, String code) {
        java.util.List<String> found = JsonPath.read(body, "$.response.items[?(@.code=='" + code + "')].status");
        return found.get(0);
    }

    @Test
    void thePageReportsExpiredAndUsedLinks() throws Exception {
        String token = register("Status", "status@example.com");
        link(token, "https://example.com/live", "live-one");
        link(token, "https://example.com/old", "old-one");
        createLink(token, "{\"url\":\"https://example.com/once\",\"alias\":\"once-one\",\"oneTime\":true}");
        jdbc.update("UPDATE short_url SET expires_at = now() - interval '1 hour' WHERE code = 'old-one'");
        mvc.perform(get("/r/once-one").with(freshClient())).andExpect(status().isTemporaryRedirect());

        String body = json(mvc.perform(get("/api/me/links").with(freshClient()).with(loggedIn(token))).andReturn());
        assertThat(statusOf(body, "live-one")).isEqualTo("active");
        assertThat(statusOf(body, "old-one")).isEqualTo("expired");
        assertThat(statusOf(body, "once-one")).isEqualTo("used");

        mvc.perform(get("/api/me/summary").with(freshClient()).with(loggedIn(token)))
                .andExpect(jsonPath("$.response.totalLinks").value(3))
                .andExpect(jsonPath("$.response.activeLinks").value(1))
                .andExpect(jsonPath("$.response.expiredLinks").value(1));
    }

    @Test
    void clickCountsIncludeClicksStillBufferedInRedis() throws Exception {
        String token = register("Clicks", "clicks@example.com");
        link(token, "https://example.com/c", "click-me");
        for (int i = 0; i < 3; i++) {
            mvc.perform(get("/r/click-me").with(freshClient())).andExpect(status().isTemporaryRedirect());
        }

        mvc.perform(get("/api/me/links").with(freshClient()).with(loggedIn(token)))
                .andExpect(jsonPath("$.response.items[0].clicks").value(3));
    }

    @Test
    void youCannotSeeOrChangeSomeoneElsesLinks() throws Exception {
        String alice = register("Alice", "a2@example.com");
        String bob = register("Bob", "b2@example.com");
        link(alice, "https://example.com/alice-private", "alices-link");

        mvc.perform(delete("/api/shorturl/alices-link").with(freshClient()).with(loggedIn(bob))).andExpect(status().isForbidden());
        mvc.perform(patch("/api/shorturl/alices-link").with(freshClient()).with(loggedIn(bob))
                .contentType(MediaType.APPLICATION_JSON).content("{\"url\":\"https://evil.example.com/\"}")).andExpect(status().isForbidden());
        mvc.perform(get("/api/me/links").with(freshClient()).with(loggedIn(bob)))
                .andExpect(jsonPath("$.response.totalItems").value(0));
        assertThat(jdbc.queryForObject("SELECT url FROM short_url WHERE code = 'alices-link'", String.class))
                .isEqualTo("https://example.com/alice-private");
    }

    @Test
    void deletingWithTheSessionWorksAndEvictsTheCache() throws Exception {
        String token = register("Deleter", "deleter@example.com");
        link(token, "https://example.com/bye", "bye-bye");
        mvc.perform(get("/r/bye-bye").with(freshClient())).andExpect(status().isTemporaryRedirect()); // cached now

        mvc.perform(delete("/api/shorturl/bye-bye").with(freshClient()).with(cookieOnly(token))).andExpect(status().isForbidden()); // no CSRF header
        mvc.perform(delete("/api/shorturl/bye-bye").with(freshClient()).with(loggedIn(token))).andExpect(status().isNoContent());

        mvc.perform(get("/r/bye-bye").with(freshClient())).andExpect(status().isNotFound());
    }

    @Test
    void editingChangesTheTargetEvenForAlreadyCachedLinks() throws Exception {
        String token = register("Editor", "editor@example.com");
        link(token, "https://example.com/before", "edit-me");
        mvc.perform(get("/r/edit-me").with(freshClient())).andExpect(header().string("Location", "https://example.com/before"));

        mvc.perform(patch("/api/shorturl/edit-me").with(freshClient()).with(loggedIn(token)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com/after\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.response.url").value("https://example.com/after"))
                .andExpect(jsonPath("$.response.code").value("edit-me"));

        mvc.perform(get("/r/edit-me").with(freshClient())).andExpect(header().string("Location", "https://example.com/after"));
    }

    @Test
    void editingValidatesTheNewTargetLikeCreatingDoes() throws Exception {
        String token = register("Strict", "strict@example.com");
        link(token, "https://example.com/ok", "strict-one");

        for (String bad : new String[]{"http://localhost/admin", "ftp://example.com/x", "http://192.168.0.1/"}) {
            mvc.perform(patch("/api/shorturl/strict-one").with(freshClient()).with(loggedIn(token))
                    .contentType(MediaType.APPLICATION_JSON).content("{\"url\":\"" + bad + "\"}")).andExpect(status().isBadRequest());
        }
        assertThat(jdbc.queryForObject("SELECT url FROM short_url WHERE code = 'strict-one'", String.class)).isEqualTo("https://example.com/ok");
    }

    @Test
    void theExpiryCanBeSetClearedAndRevivesAnExpiredLink() throws Exception {
        String token = register("Expiry", "expiry@example.com");
        link(token, "https://example.com/exp", "exp-link");
        jdbc.update("UPDATE short_url SET expires_at = now() - interval '1 hour' WHERE code = 'exp-link'");
        mvc.perform(get("/r/exp-link").with(freshClient())).andExpect(status().isGone());

        Instant future = Instant.now().plus(2, ChronoUnit.DAYS);
        mvc.perform(patch("/api/shorturl/exp-link").with(freshClient()).with(loggedIn(token)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"expiresAt\":\"" + future + "\"}")).andExpect(status().isOk());
        mvc.perform(get("/r/exp-link").with(freshClient())).andExpect(status().isTemporaryRedirect());

        mvc.perform(patch("/api/shorturl/exp-link").with(freshClient()).with(loggedIn(token)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"clearExpiry\":true}")).andExpect(status().isOk()).andExpect(jsonPath("$.response.expiresAt").doesNotExist());
        assertThat(jdbc.queryForObject("SELECT expires_at FROM short_url WHERE code = 'exp-link'", Object.class)).isNull();

        mvc.perform(patch("/api/shorturl/exp-link").with(freshClient()).with(loggedIn(token)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"expiresAt\":\"2020-01-01T00:00:00Z\"}")).andExpect(status().isBadRequest());
    }

    @Test
    void editingAnUnknownLinkIs404() throws Exception {
        String token = register("Nope", "nope@example.com");

        mvc.perform(patch("/api/shorturl/does-not-exist").with(freshClient()).with(loggedIn(token))
                .contentType(MediaType.APPLICATION_JSON).content("{\"url\":\"https://example.com/\"}")).andExpect(status().isNotFound());
    }
}
