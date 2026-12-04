package com.ayush.waypoint.controller.api;

import com.ayush.waypoint.config.ConfigProperty;
import com.ayush.waypoint.data.LinkDto;
import com.ayush.waypoint.domain.Owner;
import com.ayush.waypoint.domain.ShortUrl;
import com.ayush.waypoint.service.ClickCounter;
import com.ayush.waypoint.service.RequestAuthenticator;
import com.ayush.waypoint.service.ShortUrlService;
import com.ayush.waypoint.service.StatsService;
import com.ayush.waypoint.utils.ApiUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/** The logged-in owner's own links and numbers (session cookie or API key). */
@Tag(name = "My links")
@RestController
@RequestMapping("/api/me")
public class MeController {

    private final RequestAuthenticator authenticator;
    private final ShortUrlService links;
    private final StatsService stats;
    private final ClickCounter clickCounter;
    private final ConfigProperty config;

    public MeController(RequestAuthenticator authenticator, ShortUrlService links, StatsService stats,
                        ClickCounter clickCounter, ConfigProperty config) {
        this.authenticator = authenticator;
        this.links = links;
        this.stats = stats;
        this.clickCounter = clickCounter;
        this.config = config;
    }

    @Operation(summary = "My links, newest first", description = "q matches the code or the target URL.")
    @GetMapping("/links")
    public ApiUtils.ApiResult<LinkDto.Page> myLinks(HttpServletRequest request,
                                                    @RequestParam(defaultValue = "") String q,
                                                    @RequestParam(defaultValue = "0") int page,
                                                    @RequestParam(defaultValue = "20") int size) {
        Owner owner = authenticator.require(request);
        Page<ShortUrl> result = links.list(owner.getId(), q, page, size);
        Instant now = Instant.now();
        List<LinkDto.Item> items = result.getContent().stream()
                .map(l -> new LinkDto.Item(l, config.shortUrlFor(l.getCode()), l.getCount() + clickCounter.pending(l.getId()), now))
                .toList();
        return ApiUtils.success(new LinkDto.Page(items, result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages()));
    }

    @Operation(summary = "Totals for my links")
    @GetMapping("/summary")
    public ApiUtils.ApiResult<LinkDto.SummaryRes> summary(HttpServletRequest request) {
        ShortUrlService.Summary s = links.summary(authenticator.require(request).getId());
        return ApiUtils.success(new LinkDto.SummaryRes(s.totalLinks(), s.totalClicks(), s.activeLinks(), s.expiredLinks()));
    }

    @Operation(summary = "Clicks per day across all my links", description = "UTC days, last N (1-90), zeros included.")
    @GetMapping("/clicks")
    public ApiUtils.ApiResult<List<LinkDto.DayPointRes>> clicks(HttpServletRequest request,
                                                                @RequestParam(defaultValue = "30") int days) {
        Owner owner = authenticator.require(request);
        return ApiUtils.success(stats.forOwner(owner.getId(), days).stream()
                .map(p -> new LinkDto.DayPointRes(p.day(), p.clicks())).toList());
    }
}
