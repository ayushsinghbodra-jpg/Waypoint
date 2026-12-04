package com.ayush.waypoint.controller.api;

import com.ayush.waypoint.config.ConfigProperty;
import com.ayush.waypoint.data.LinkDto;
import com.ayush.waypoint.data.ShortUrlDto;
import com.ayush.waypoint.domain.Owner;
import com.ayush.waypoint.domain.ShortUrl;
import com.ayush.waypoint.service.ClickCounter;
import com.ayush.waypoint.service.QrCodeService;
import com.ayush.waypoint.service.RequestAuthenticator;
import com.ayush.waypoint.service.ShortUrlService;
import com.ayush.waypoint.service.StatsService;
import com.ayush.waypoint.utils.ApiUtils;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.List;

@Tag(name = "Short URLs")
@RestController
@RequestMapping("/api/shorturl")
public class ShortUrlController {

    private final ConfigProperty config;
    private final ShortUrlService shortUrlService;
    private final RequestAuthenticator authenticator;
    private final QrCodeService qrCodeService;
    private final ClickCounter clickCounter;
    private final StatsService statsService;
    private final Counter shortenRequests;

    public ShortUrlController(ConfigProperty config, ShortUrlService shortUrlService, RequestAuthenticator authenticator,
                              QrCodeService qrCodeService, ClickCounter clickCounter, StatsService statsService,
                              MeterRegistry registry) {
        this.config = config;
        this.shortUrlService = shortUrlService;
        this.authenticator = authenticator;
        this.qrCodeService = qrCodeService;
        this.clickCounter = clickCounter;
        this.statsService = statsService;
        this.shortenRequests = Counter.builder("waypoint.shorten.requests")
                .description("Accepted requests to create a short URL").register(registry);
    }

    @Operation(summary = "Create a short URL",
            description = "Every call creates a new code. Logged in (cookie) or with X-API-Key, the link is yours and you can manage it later. "
                    + "Optional: a custom alias, an expiry, or one-time use.")
    @PostMapping
    public ResponseEntity<ApiUtils.ApiResult<ShortUrlDto.Res>> generateUrl(@RequestBody @Valid ShortUrlDto.Req req,
                                                                           HttpServletRequest request) {
        Long ownerId = authenticator.authenticate(request).map(Owner::getId).orElse(null);

        ShortUrl link = shortUrlService.create(new ShortUrlService.CreateCommand(
                req.getUrl(), req.getAlias(), req.getExpiresAt(), Boolean.TRUE.equals(req.getOneTime()), ownerId));
        shortenRequests.increment();

        ShortUrlDto.Res body = new ShortUrlDto.Res(config.shortUrlFor(link.getCode()), link.getCode(),
                link.getExpiresAt(), link.isOneTime());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiUtils.success(body));
    }

    @Operation(summary = "Click statistics for a short URL",
            description = "Includes clicks still waiting in the Redis buffer, so the count is current.")
    @GetMapping("/{code}/stats")
    public ApiUtils.ApiResult<ShortUrlDto.StatsRes> getStats(@PathVariable String code) {
        ShortUrl link = shortUrlService.getByCode(code);
        return ApiUtils.success(new ShortUrlDto.StatsRes(
                link.getCount() + clickCounter.pending(link.getId()), link.getExpiresAt(), link.isOneTime(), link.isConsumed()));
    }

    @Operation(summary = "Clicks per day for a short URL", description = "UTC days, last N (1-90), zeros included.")
    @GetMapping("/{code}/clicks")
    public ApiUtils.ApiResult<List<LinkDto.DayPointRes>> clicksPerDay(@PathVariable String code,
                                                                      @RequestParam(defaultValue = "30") int days) {
        ShortUrl link = shortUrlService.getByCode(code);
        return ApiUtils.success(statsService.forLink(link, days).stream()
                .map(p -> new LinkDto.DayPointRes(p.day(), p.clicks())).toList());
    }

    @Operation(summary = "QR code (PNG) that points at the short URL")
    @GetMapping(value = "/{code}/qr.png", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> qr(@PathVariable String code, @RequestParam(defaultValue = "256") int size) {
        ShortUrl link = shortUrlService.getByCode(code);
        byte[] png = qrCodeService.png(config.shortUrlFor(link.getCode()), size);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePublic())
                .contentType(MediaType.IMAGE_PNG)
                .body(png);
    }

    @Operation(summary = "Change a link's target and/or expiry", description = "Owner only. The code does not change. Fields left out are kept.")
    @PatchMapping("/{code}")
    public ApiUtils.ApiResult<LinkDto.Item> update(@PathVariable String code, @RequestBody @Valid LinkDto.UpdateReq req,
                                                   HttpServletRequest request) {
        Owner owner = authenticator.require(request);
        ShortUrl link = shortUrlService.update(code, owner.getId(), req.getUrl(), req.getExpiresAt(),
                Boolean.TRUE.equals(req.getClearExpiry()));
        return ApiUtils.success(new LinkDto.Item(link, config.shortUrlFor(code),
                link.getCount() + clickCounter.pending(link.getId()), java.time.Instant.now()));
    }

    @Operation(summary = "Delete a short URL", description = "Only the owner that created the link may delete it.")
    @DeleteMapping("/{code}")
    public ResponseEntity<Void> delete(@PathVariable String code, HttpServletRequest request) {
        Owner owner = authenticator.require(request);
        shortUrlService.delete(code, owner.getId());
        return ResponseEntity.noContent().build();
    }
}
