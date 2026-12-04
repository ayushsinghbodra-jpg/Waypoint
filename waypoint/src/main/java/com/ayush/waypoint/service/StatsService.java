package com.ayush.waypoint.service;

import com.ayush.waypoint.domain.ShortUrl;
import com.ayush.waypoint.repository.LinkStatsRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Daily click series for charts. Days are UTC; every day in the window is present, with 0 when nothing happened. */
@Service
public class StatsService {

    public record DayPoint(LocalDate day, long clicks) {
    }

    public static final int MAX_DAYS = 90;

    private final LinkStatsRepository stats;
    private final ClickCounter clickCounter;

    public StatsService(LinkStatsRepository stats, ClickCounter clickCounter) {
        this.stats = stats;
        this.clickCounter = clickCounter;
    }

    public List<DayPoint> forLink(ShortUrl link, int days) {
        LocalDate from = windowStart(days);
        Map<LocalDate, Long> stored = stats.dailyForLink(link.getId(), from);
        // clicks still waiting in the Redis buffer have not reached the table yet
        clickCounter.pendingByDay(link.getId()).forEach((day, clicks) -> stored.merge(day, clicks, Long::sum));
        return fill(stored, from, days);
    }

    public List<DayPoint> forOwner(Long ownerId, int days) {
        LocalDate from = windowStart(days);
        return fill(stats.dailyForOwner(ownerId, from), from, days);
    }

    static int clampDays(int days) {
        return Math.max(1, Math.min(MAX_DAYS, days));
    }

    private static LocalDate windowStart(int days) {
        return LocalDate.now(ZoneOffset.UTC).minusDays(clampDays(days) - 1L);
    }

    private static List<DayPoint> fill(Map<LocalDate, Long> data, LocalDate from, int days) {
        List<DayPoint> points = new ArrayList<>();
        for (int i = 0; i < clampDays(days); i++) {
            LocalDate day = from.plusDays(i);
            points.add(new DayPoint(day, data.getOrDefault(day, 0L)));
        }
        return points;
    }
}
