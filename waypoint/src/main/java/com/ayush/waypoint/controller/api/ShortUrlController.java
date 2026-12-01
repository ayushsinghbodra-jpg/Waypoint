package com.ayush.waypoint.controller.api;

import com.ayush.waypoint.config.ConfigProperty;
import com.ayush.waypoint.data.ShortUrlDto;
import com.ayush.waypoint.domain.Owner;
import com.ayush.waypoint.domain.ShortUrl;
import com.ayush.waypoint.exception.UnauthorizedException;
import com.ayush.waypoint.service.ClickCounter;
import com.ayush.waypoint.service.OwnerService;
import com.ayush.waypoint.service.QrCodeService;
import com.ayush.waypoint.service.ShortUrlService;
import com.ayush.waypoint.utils.ApiUtils;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;

@Tag(name = "Short URLs")
@RestController
@RequestMapping("/api/shorturl")
public class ShortUrlController {
    static final String API_KEY_HEADER = "X-API-Key";

    private final ConfigProperty config;
    private final ShortUrlService shortUrlService;
    private final OwnerService ownerService;
    private final QrCodeService qrCodeService;
    private final ClickCounter clickCounter;
    private final Counter shortenRequests;

    public ShortUrlController(ConfigProperty config, ShortUrlService shortUrlService, OwnerService ownerService,
                              QrCodeService qrCodeService, ClickCounter clickCounter, MeterRegistry registry) {
        this.config = config;
        this.shortUrlService = shortUrlService;
        this.ownerService = ownerService;
        this.qrCodeService = qrCodeService;
        this.clickCounter = clickCounter;
        this.shortenRequests = Counter.builder("waypoint.shorten.requests")
                .description("Accepted requests to create a short URL").register(registry);
    }

    @Operation(summary = "Create a short URL",
            description = "Every call creates a new code. Send X-API-Key to own the link (needed to delete it later). "
                    + "Optional: a custom alias, an expiry, or one-time use.")
    @PostMapping
    public ResponseEntity<ApiUtils.ApiResult<ShortUrlDto.Res>> generateUrl(
            @RequestBody @Valid ShortUrlDto.Req req,
            @Parameter(description = "Owner API key (optional)") @RequestHeader(name = API_KEY_HEADER, required = false) String apiKey) {
        Long ownerId = apiKey == null ? null : authenticate(apiKey).getId();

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

    @Operation(summary = "QR code (PNG) that points at the short URL")
    @GetMapping(value = "/{code}/qr.png", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> qr(@PathVariable String code,
                                     @RequestParam(defaultValue = "256") int size) {
        ShortUrl link = shortUrlService.getByCode(code);
        byte[] png = qrCodeService.png(config.shortUrlFor(link.getCode()), size);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePublic())
                .contentType(MediaType.IMAGE_PNG)
                .body(png);
    }

    @Operation(summary = "Delete a short URL", description = "Only the owner that created the link may delete it.")
    @DeleteMapping("/{code}")
    public ResponseEntity<Void> delete(@PathVariable String code,
                                       @RequestHeader(name = API_KEY_HEADER, required = false) String apiKey) {
        if (apiKey == null) {
            throw new UnauthorizedException("Missing or invalid API key");
        }
        shortUrlService.delete(code, authenticate(apiKey).getId());
        return ResponseEntity.noContent().build();
    }

    private Owner authenticate(String apiKey) {
        return ownerService.authenticate(apiKey)
                .orElseThrow(() -> new UnauthorizedException("Missing or invalid API key"));
    }
}
