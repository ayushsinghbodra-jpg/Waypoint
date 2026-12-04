package com.ayush.waypoint.controller.api;

import com.ayush.waypoint.data.LinkDto;
import com.ayush.waypoint.service.RedisAvailability;
import com.ayush.waypoint.utils.ApiUtils;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.lang.management.ManagementFactory;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A small public status page feed. Deliberately not the actuator: those endpoints are for Prometheus and
 * the orchestrator and are hidden from the public proxy, while this shows only what a visitor may know.
 */
@Tag(name = "Status")
@RestController
@RequestMapping("/api/status")
public class StatusController {

    private final JdbcTemplate jdbc;
    private final RedisAvailability redis;
    private final MeterRegistry registry;
    private final ObjectProvider<BuildProperties> build;

    public StatusController(JdbcTemplate jdbc, RedisAvailability redis, MeterRegistry registry, ObjectProvider<BuildProperties> build) {
        this.jdbc = jdbc;
        this.redis = redis;
        this.registry = registry;
        this.build = build;
    }

    @Operation(summary = "Is the service healthy?",
            description = "UP, DEGRADED (Redis unavailable: links still work from the database) or DOWN (database unavailable).")
    @GetMapping
    public ApiUtils.ApiResult<LinkDto.StatusRes> status() {
        Map<String, String> checks = new LinkedHashMap<>();
        long linksCreated = 0;
        boolean databaseUp;
        try {
            Long count = jdbc.queryForObject("SELECT count(*) FROM short_url", Long.class);
            linksCreated = count == null ? 0 : count;
            databaseUp = true;
        } catch (RuntimeException e) {
            databaseUp = false;
        }
        checks.put("application", "up");
        checks.put("database", databaseUp ? "up" : "down");
        checks.put("redis", redis.isOpen() ? "degraded" : "up");

        String overall = !databaseUp ? "DOWN" : redis.isOpen() ? "DEGRADED" : "UP";
        long redirects = registry.find("waypoint.redirect").timers().stream().mapToLong(Timer::count).sum();
        BuildProperties info = build.getIfAvailable();
        long uptime = ManagementFactory.getRuntimeMXBean().getUptime() / 1000;
        return ApiUtils.success(new LinkDto.StatusRes(overall, checks, info == null ? "dev" : info.getVersion(),
                uptime, redirects, linksCreated));
    }
}
