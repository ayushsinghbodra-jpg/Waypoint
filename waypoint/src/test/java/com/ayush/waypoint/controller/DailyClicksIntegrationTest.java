package com.ayush.waypoint.controller;

import com.ayush.waypoint.service.ClickCounter;
import com.ayush.waypoint.support.AbstractWebTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class DailyClicksIntegrationTest extends AbstractWebTest {

    @Autowired
    private ClickCounter clickCounter;

    private long idOf(String code) {
        return jdbc.queryForObject("SELECT id FROM short_url WHERE code = ?", Long.class, code);
    }

    @Test
    void theSeriesHasOnePointPerDayWithZerosForQuietDays() throws Exception {
        createLink(null, "{\"url\":\"https://example.com/d\",\"alias\":\"daily-zero\"}");

        mvc.perform(get("/api/shorturl/daily-zero/clicks?days=7").with(freshClient()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.response.length()").value(7))
                .andExpect(jsonPath("$.response[6].day").value(LocalDate.now(ZoneOffset.UTC).toString()))
                .andExpect(jsonPath("$.response[6].clicks").value(0))
                .andExpect(jsonPath("$.response[0].clicks").value(0));
    }

    @Test
    void bufferedClicksAppearTodayAtOnceAndStayAfterTheFlush() throws Exception {
        createLink(null, "{\"url\":\"https://example.com/d\",\"alias\":\"daily-buf\"}");
        long id = idOf("daily-buf");
        for (int i = 0; i < 4; i++) {
            clickCounter.record(id);
        }

        mvc.perform(get("/api/shorturl/daily-buf/clicks?days=3").with(freshClient())).andExpect(jsonPath("$.response[2].clicks").value(4));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM link_daily_clicks", Long.class)).as("not flushed yet").isZero();

        clickCounter.flush();

        assertThat(jdbc.queryForObject("SELECT clicks FROM link_daily_clicks WHERE link_id = ?", Long.class, id)).isEqualTo(4L);
        mvc.perform(get("/api/shorturl/daily-buf/clicks?days=3").with(freshClient())).andExpect(jsonPath("$.response[2].clicks").value(4));
        clickCounter.record(id);
        mvc.perform(get("/api/shorturl/daily-buf/clicks?days=3").with(freshClient())).andExpect(jsonPath("$.response[2].clicks").value(5));
    }

    @Test
    void earlierDaysComeFromTheTable() throws Exception {
        createLink(null, "{\"url\":\"https://example.com/d\",\"alias\":\"daily-old\"}");
        long id = idOf("daily-old");
        jdbc.update("INSERT INTO link_daily_clicks (link_id, day, clicks) VALUES (?, current_date - 2, 9)", id);

        mvc.perform(get("/api/shorturl/daily-old/clicks?days=5").with(freshClient()))
                .andExpect(jsonPath("$.response[2].clicks").value(9));
    }

    @Test
    void theWindowIsClampedToBetweenOneAndNinetyDays() throws Exception {
        createLink(null, "{\"url\":\"https://example.com/d\",\"alias\":\"daily-clamp\"}");

        mvc.perform(get("/api/shorturl/daily-clamp/clicks?days=0").with(freshClient())).andExpect(jsonPath("$.response.length()").value(1));
        mvc.perform(get("/api/shorturl/daily-clamp/clicks?days=100000").with(freshClient())).andExpect(jsonPath("$.response.length()").value(90));
    }

    @Test
    void aFlushWritesBothTheTotalAndTheDailyRow() throws Exception {
        createLink(null, "{\"url\":\"https://example.com/d\",\"alias\":\"daily-flush\"}");
        long id = idOf("daily-flush");
        clickCounter.record(id);
        clickCounter.record(id);
        clickCounter.flush();

        assertThat(jdbc.queryForObject("SELECT count FROM short_url WHERE id = ?", Long.class, id)).isEqualTo(2L);
        assertThat(jdbc.queryForObject("SELECT sum(clicks) FROM link_daily_clicks WHERE link_id = ?", Long.class, id)).isEqualTo(2L);
    }

    @Test
    void deletingALinkDeletesItsHistoryAndOwnerTotalsAddUp() throws Exception {
        String token = register("Totals", "totals@example.com");
        createLink(token, "{\"url\":\"https://example.com/a\",\"alias\":\"total-a\"}");
        createLink(token, "{\"url\":\"https://example.com/b\",\"alias\":\"total-b\"}");
        long a = idOf("total-a");
        long b = idOf("total-b");
        for (int i = 0; i < 2; i++) clickCounter.record(a);
        for (int i = 0; i < 3; i++) clickCounter.record(b);
        clickCounter.flush();

        mvc.perform(get("/api/me/clicks?days=2").with(freshClient()).with(loggedIn(token)))
                .andExpect(jsonPath("$.response[1].clicks").value(5));

        jdbc.update("DELETE FROM short_url WHERE id = ?", a);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM link_daily_clicks WHERE link_id = ?", Long.class, a)).isZero();
        mvc.perform(get("/api/me/clicks?days=2").with(freshClient()).with(loggedIn(token)))
                .andExpect(jsonPath("$.response[1].clicks").value(3));
    }

    @Test
    void clicksForADeletedLinkAreDroppedWithoutErrors() {
        createLinkQuietly("daily-gone");
        long id = idOf("daily-gone");
        clickCounter.record(id);
        jdbc.update("DELETE FROM short_url WHERE id = ?", id);

        clickCounter.flush();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM link_daily_clicks", Long.class)).isZero();
    }

    private void createLinkQuietly(String alias) {
        try {
            createLink(null, "{\"url\":\"https://example.com/d\",\"alias\":\"" + alias + "\"}");
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
