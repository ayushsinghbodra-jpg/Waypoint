package com.ayush.waypoint.controller;

import com.ayush.waypoint.exception.NotFoundException;
import com.ayush.waypoint.service.ShortUrlService;
import com.ayush.waypoint.utils.UrlShortUtil;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;

@Controller
public class HomeController {
    private static final Logger log = LoggerFactory.getLogger(HomeController.class);
    private final ShortUrlService shortUrlService;
    private final UrlShortUtil urlShortUtil;

    public HomeController(ShortUrlService shortUrlService, UrlShortUtil urlShortUtil) {
        this.shortUrlService = shortUrlService;
        this.urlShortUtil = urlShortUtil;
    }

    /**
     * Unknown or malformed codes get a real 404 (with the HTML not-found page).
     * Anything else that goes wrong (database or cache outage, bugs) is NOT
     * reported as "not found": it propagates and becomes a 5xx.
     */
    @GetMapping("/r/{path}")
    public ModelAndView redirect(@PathVariable String path, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-cache, no-store, must-revalidate");
        response.setHeader("Pragma", "no-cache");
        response.setHeader("Expires", "0");

        Long id;
        String targetUrl;
        try {
            id = urlShortUtil.decode(path);
            targetUrl = shortUrlService.findById(id);
        } catch (NotFoundException | IllegalArgumentException e) {
            log.warn("Short URL not found for path: {}", path);
            return new ModelAndView("not-found", HttpStatus.NOT_FOUND);
        }

        // Only count clicks that resolve to a real link.
        shortUrlService.increaseCount(id);

        RedirectView redirectView = new RedirectView(targetUrl);
        redirectView.setStatusCode(HttpStatus.TEMPORARY_REDIRECT);
        return new ModelAndView(redirectView);
    }

    @GetMapping("/not-found")
    public String notFound() {
        return "not-found";
    }
}
