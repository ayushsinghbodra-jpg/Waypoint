package com.ayush.waypoint.service;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Rules for custom aliases (the "code" part of /r/{code}). Aliases are case-sensitive. */
public final class AliasPolicy {

    public static final Pattern SHAPE = Pattern.compile("[A-Za-z0-9_-]{3,32}");

    /** Words that must stay free for routes, assets and future vanity paths. */
    private static final Set<String> RESERVED = Set.of(
            "api", "r", "admin", "actuator", "static", "css", "js", "images", "assets", "favicon.ico",
            "not-found", "gone", "health", "swagger-ui", "v3", "docs", "index", "qr", "stats",
            "login", "logout", "owners", "www", "app", "robots.txt", "sitemap.xml");

    private AliasPolicy() {
    }

    /** @throws IllegalArgumentException with a user-facing message if the alias is not allowed */
    public static void validate(String alias) {
        if (!SHAPE.matcher(alias).matches()) {
            throw new IllegalArgumentException("Alias must be 3-32 characters: letters, digits, '-' or '_'");
        }
        if (RESERVED.contains(alias.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("Alias is reserved");
        }
    }
}
