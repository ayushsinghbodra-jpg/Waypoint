package com.ayush.waypoint.controller.api;

import com.ayush.waypoint.data.LinkDto;
import com.ayush.waypoint.service.ShortUrlService;
import com.ayush.waypoint.utils.ApiUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Short URLs")
@RestController
@RequestMapping("/api/aliases")
public class AliasController {

    private final ShortUrlService links;

    public AliasController(ShortUrlService links) {
        this.links = links;
    }

    @Operation(summary = "Is this alias free?", description = "Used for live feedback while typing. 'available: false' includes a reason.")
    @GetMapping("/{alias}")
    public ApiUtils.ApiResult<LinkDto.AliasRes> check(@PathVariable String alias) {
        String problem = links.aliasProblem(alias);
        return ApiUtils.success(new LinkDto.AliasRes(alias, problem == null, problem));
    }
}
