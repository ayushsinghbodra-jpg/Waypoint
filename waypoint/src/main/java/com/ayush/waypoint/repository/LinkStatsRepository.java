package com.ayush.waypoint.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

/** Per-day click counts (table link_daily_clicks). Days are UTC. */
@Repository
public class LinkStatsRepository {

    private final JdbcTemplate jdbc;

    public LinkStatsRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Adds clicks to a link's day. Does nothing if the link no longer exists (its clicks are dropped). */
    @Transactional
    public void addDaily(long linkId, LocalDate day, long clicks) {
        jdbc.update("""
                INSERT INTO link_daily_clicks (link_id, day, clicks)
                SELECT id, ?, ? FROM short_url WHERE id = ?
                ON CONFLICT (link_id, day) DO UPDATE SET clicks = link_daily_clicks.clicks + EXCLUDED.clicks
                """, java.sql.Date.valueOf(day), clicks, linkId);
    }

    public Map<LocalDate, Long> dailyForLink(long linkId, LocalDate from) {
        Map<LocalDate, Long> result = new LinkedHashMap<>();
        jdbc.query("SELECT day, clicks FROM link_daily_clicks WHERE link_id = ? AND day >= ? ORDER BY day",
                rs -> {
                    result.put(rs.getDate(1).toLocalDate(), rs.getLong(2));
                }, linkId, java.sql.Date.valueOf(from));
        return result;
    }

    public Map<LocalDate, Long> dailyForOwner(long ownerId, LocalDate from) {
        Map<LocalDate, Long> result = new LinkedHashMap<>();
        jdbc.query("""
                SELECT d.day, SUM(d.clicks) FROM link_daily_clicks d JOIN short_url s ON s.id = d.link_id
                WHERE s.owner_id = ? AND d.day >= ? GROUP BY d.day ORDER BY d.day
                """, rs -> {
            result.put(rs.getDate(1).toLocalDate(), rs.getLong(2));
        }, ownerId, java.sql.Date.valueOf(from));
        return result;
    }
}
