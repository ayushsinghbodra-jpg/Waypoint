package com.ayush.waypoint.controller;

import com.ayush.waypoint.service.ClickCounter;
import com.ayush.waypoint.service.ShortUrlService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;

import java.time.Duration;

@Controller
public class HomeController {
    private static final Logger log = LoggerFactory.getLogger(HomeController.class);
    private final ShortUrlService shortUrlService;
    private final ClickCounter clickCounter;
    private final MeterRegistry registry;

    public HomeController(ShortUrlService shortUrlService, ClickCounter clickCounter, MeterRegistry registry) {
        this.shortUrlService = shortUrlService;
        this.clickCounter = clickCounter;
        this.registry = registry;
    }

    /**
     * 307 to the target; 404 for unknown or malformed codes; 410 for links that
     * expired or were already used. Anything else that goes wrong (database
     * outage, bugs) is NOT reported as "not found": it propagates as a 5xx.
     */
    @GetMapping("/r/{code}")
    public ModelAndView redirect(@PathVariable String code, HttpServletResponse response) {
        Timer.Sample sample = Timer.start(registry);
        String outcome = "error";
        try {
            response.setHeader("Cache-Control", "no-cache, no-store, must-revalidate");
            response.setHeader("Pragma", "no-cache");
            response.setHeader("Expires", "0");

            ShortUrlService.Resolution resolution = shortUrlService.resolve(code);
            switch (resolution.status()) {
                case NOT_FOUND -> {
                    log.warn("Short URL not found for code: {}", code);
                    outcome = "not_found";
                    return new ModelAndView("not-found", HttpStatus.NOT_FOUND);
                }
                case GONE -> {
                    outcome = "gone";
                    return new ModelAndView("gone", HttpStatus.GONE);
                }
                default -> {
                    // Only count clicks that resolve to a real link.
                    clickCounter.record(resolution.id());
                    RedirectView redirectView = new RedirectView(resolution.url());
                    redirectView.setStatusCode(HttpStatus.TEMPORARY_REDIRECT);
                    outcome = "found";
                    return new ModelAndView(redirectView);
                }
            }
        } finally {
            sample.stop(Timer.builder("waypoint.redirect")
                    .description("Time to resolve a short code and answer the redirect")
                    .tag("outcome", outcome)
                    .publishPercentileHistogram()
                    // exact bucket boundaries the latency SLO is computed from (see docs/SLO.md)
                    .serviceLevelObjectives(Duration.ofMillis(50), Duration.ofMillis(100), Duration.ofMillis(250),
                            Duration.ofMillis(500), Duration.ofSeconds(1))
                    .register(registry));
        }
    }

    @GetMapping("/not-found")
    public String notFound() {
        return "not-found";
    }
}
