package com.ayush.waypoint.service;

import com.ayush.waypoint.domain.Owner;
import com.ayush.waypoint.exception.ForbiddenException;
import com.ayush.waypoint.exception.UnauthorizedException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

/**
 * Works out who is making a request: an {@code X-API-Key} header (for programs) or the login
 * cookie (for the website). A request that arrives with a valid cookie and changes something must
 * also carry {@code X-Requested-With: waypoint}. A browser will not add a custom header to a
 * cross-site request unless the site allows it (this one does not), so this stops other websites
 * from making a logged-in user's browser change things (CSRF). API-key requests are not affected.
 */
@Component
public class RequestAuthenticator {

    public static final String COOKIE = "wp_session";
    public static final String API_KEY_HEADER = "X-API-Key";
    public static final String CSRF_HEADER = "X-Requested-With";
    public static final String CSRF_VALUE = "waypoint";
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    private final OwnerService ownerService;
    private final AccountService accountService;

    public RequestAuthenticator(OwnerService ownerService, AccountService accountService) {
        this.ownerService = ownerService;
        this.accountService = accountService;
    }

    /**
     * The caller, or empty if the request carries no credentials at all.
     *
     * @throws UnauthorizedException if credentials are present but wrong
     * @throws ForbiddenException    if a cookie-authenticated request that changes data lacks the CSRF header
     */
    public Optional<Owner> authenticate(HttpServletRequest request) {
        String apiKey = request.getHeader(API_KEY_HEADER);
        if (apiKey != null) {
            return Optional.of(ownerService.authenticate(apiKey)
                    .orElseThrow(() -> new UnauthorizedException("Missing or invalid API key")));
        }
        String token = sessionToken(request);
        if (token == null) {
            return Optional.empty();
        }
        Optional<Owner> owner = accountService.ownerForSession(token);
        if (owner.isEmpty()) {
            return Optional.empty();                      // stale cookie: behave as logged out
        }
        if (!SAFE_METHODS.contains(request.getMethod()) && !CSRF_VALUE.equals(request.getHeader(CSRF_HEADER))) {
            throw new ForbiddenException("Missing " + CSRF_HEADER + " header");
        }
        return owner;
    }

    public Owner require(HttpServletRequest request) {
        return authenticate(request).orElseThrow(() -> new UnauthorizedException("Please log in"));
    }

    public static String sessionToken(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie c : cookies) {
            if (COOKIE.equals(c.getName())) {
                return c.getValue();
            }
        }
        return null;
    }

    public static String sessionCookie(String token, Duration maxAge, boolean secure) {
        return ResponseCookie.from(COOKIE, token)
                .httpOnly(true).secure(secure).sameSite("Lax").path("/").maxAge(maxAge).build().toString();
    }

    public static String clearedSessionCookie(boolean secure) {
        return sessionCookie("", Duration.ZERO, secure);
    }
}
