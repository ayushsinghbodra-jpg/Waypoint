package com.ayush.waypoint.controller.api;

import com.ayush.waypoint.data.AccountDto;
import com.ayush.waypoint.domain.Owner;
import com.ayush.waypoint.service.AccountService;
import com.ayush.waypoint.service.RequestAuthenticator;
import com.ayush.waypoint.utils.ApiUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@Tag(name = "Accounts")
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AccountService accounts;
    private final RequestAuthenticator authenticator;

    public AuthController(AccountService accounts, RequestAuthenticator authenticator) {
        this.accounts = accounts;
        this.authenticator = authenticator;
    }

    @Operation(summary = "Create an account and log in", description = "Sets an HttpOnly session cookie.")
    @PostMapping("/register")
    public ResponseEntity<ApiUtils.ApiResult<AccountDto.UserRes>> register(
            @RequestBody @Valid AccountDto.RegisterReq req, HttpServletRequest request) {
        Owner owner = accounts.register(req.getName(), req.getEmail(), req.getPassword());
        return withSession(HttpStatus.CREATED, owner, request);
    }

    @Operation(summary = "Log in", description = "Sets an HttpOnly session cookie. Rate limited per client address.")
    @PostMapping("/login")
    public ResponseEntity<ApiUtils.ApiResult<AccountDto.UserRes>> login(
            @RequestBody @Valid AccountDto.LoginReq req, HttpServletRequest request) {
        Owner owner = accounts.login(req.getEmail(), req.getPassword());
        return withSession(HttpStatus.OK, owner, request);
    }

    @Operation(summary = "Log out (this browser)")
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        authenticator.require(request);
        accounts.endSession(RequestAuthenticator.sessionToken(request));
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, RequestAuthenticator.clearedSessionCookie(request.isSecure())).build();
    }

    @Operation(summary = "Log out everywhere", description = "Ends every session of this account.")
    @PostMapping("/logout-all")
    public ResponseEntity<Void> logoutAll(HttpServletRequest request) {
        Owner owner = authenticator.require(request);
        accounts.endAllSessions(owner.getId());
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, RequestAuthenticator.clearedSessionCookie(request.isSecure())).build();
    }

    @Operation(summary = "Who am I? (for the website)",
            description = "Always 200: the user, or null when not logged in. The website uses this on every page load so that being logged out is not an error.")
    @GetMapping("/session")
    public ApiUtils.ApiResult<AccountDto.UserRes> session(HttpServletRequest request) {
        return ApiUtils.success(authenticator.authenticate(request).map(AccountDto.UserRes::new).orElse(null));
    }

    @Operation(summary = "The logged-in user", description = "401 when not logged in.")
    @GetMapping("/me")
    public ApiUtils.ApiResult<AccountDto.UserRes> me(HttpServletRequest request) {
        return ApiUtils.success(new AccountDto.UserRes(authenticator.require(request)));
    }

    @Operation(summary = "Create a new API key", description = "Replaces any earlier key. The key is shown once.")
    @PostMapping("/api-key")
    public ApiUtils.ApiResult<AccountDto.ApiKeyRes> newApiKey(HttpServletRequest request) {
        Owner owner = authenticator.require(request);
        return ApiUtils.success(new AccountDto.ApiKeyRes(accounts.regenerateApiKey(owner)));
    }

    private ResponseEntity<ApiUtils.ApiResult<AccountDto.UserRes>> withSession(HttpStatus status, Owner owner, HttpServletRequest request) {
        AccountService.Session session = accounts.startSession(owner);
        String cookie = RequestAuthenticator.sessionCookie(session.token(), AccountService.SESSION_TTL, request.isSecure());
        return ResponseEntity.status(status).header(HttpHeaders.SET_COOKIE, cookie)
                .body(ApiUtils.success(new AccountDto.UserRes(owner)));
    }
}
