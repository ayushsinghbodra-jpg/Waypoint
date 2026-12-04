package com.ayush.waypoint.controller.api;

import com.ayush.waypoint.data.ShortUrlDto;
import com.ayush.waypoint.service.OwnerService;
import com.ayush.waypoint.utils.ApiUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Owners")
@RestController
@RequestMapping("/api/owners")
public class OwnerController {

    private final OwnerService ownerService;

    public OwnerController(OwnerService ownerService) {
        this.ownerService = ownerService;
    }

    @Operation(summary = "Register an owner",
            description = "Returns an API key exactly once. Send it as X-API-Key to create links you can delete later.")
    @PostMapping
    public ResponseEntity<ApiUtils.ApiResult<ShortUrlDto.OwnerRes>> register(@RequestBody @Valid ShortUrlDto.OwnerReq req) {
        OwnerService.Registration registration = ownerService.register(req.getName());
        ShortUrlDto.OwnerRes body = new ShortUrlDto.OwnerRes(
                registration.owner().getId(), registration.owner().getName(), registration.apiKey());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiUtils.success(body));
    }
}
