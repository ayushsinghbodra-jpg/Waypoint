package com.ayush.waypoint.validation;

import com.ayush.waypoint.config.ConfigProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * Decides which long URLs Waypoint is willing to shorten.
 *
 * <p>Rejected: non-http(s) schemes, loopback / private / link-local / reserved
 * IP literals (including the odd IPv4 spellings browsers accept, such as
 * {@code 2130706433} or {@code 0x7f.1}), local-only hostnames, and links that
 * point back at Waypoint's own host (redirect loops).
 *
 * <p>No DNS lookups are made, so a public hostname that <em>resolves</em> to a
 * private address is not caught. Resolving here would be slow and trivially
 * defeated by DNS rebinding, and Waypoint never fetches the target itself.
 */
@Component
public class TargetUrlPolicy {

    public static final String INVALID = "Url is invalid";
    public static final String SCHEME = "Only http and https URLs are allowed";
    public static final String OWN_HOST = "Links to this service are not allowed";
    public static final String LOCAL_HOST = "Local and private addresses are not allowed";

    private final String ownHost;

    @Autowired
    public TargetUrlPolicy(ConfigProperty config) {
        this(hostOf(config.getBaseUrl()));
    }

    public TargetUrlPolicy(String ownHost) {
        this.ownHost = ownHost == null ? null : normalize(ownHost);
    }

    /** Returns null when the URL is acceptable, otherwise the reason it is not. */
    public String check(String url) {
        URI uri;
        try {
            uri = new URI(url.trim());
        } catch (Exception e) {
            return INVALID;
        }

        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            return SCHEME;
        }

        String rawHost = uri.getHost();
        if (rawHost == null) {
            // java.net.URI does not treat spellings like "127.1" or "0x7f.0.0.1" as hostnames
            // and reports no host for them, but browsers resolve them as IPv4 addresses.
            // Read the host from the authority ourselves so they are classified, not just rejected.
            String candidate = hostFromAuthority(uri.getRawAuthority());
            if (candidate != null && endsInNumber(normalize(candidate))) {
                rawHost = candidate;
            }
        }
        if (rawHost == null || rawHost.isBlank()) {
            return INVALID;
        }
        String host = normalize(rawHost);

        if (host.equals(ownHost)) {
            return OWN_HOST;
        }
        if (host.equals("localhost") || host.endsWith(".localhost")
                || host.endsWith(".local") || host.endsWith(".internal")) {
            return LOCAL_HOST;
        }

        if (host.startsWith("[")) {
            return checkIpv6(host);
        }
        if (endsInNumber(host)) {
            long[] octets = parseIpv4(host);
            if (octets == null) {
                return INVALID;
            }
            return isBlockedIpv4(octets) ? LOCAL_HOST : null;
        }
        return null;
    }

    // --- IPv6 ---------------------------------------------------------------

    private static String checkIpv6(String bracketedHost) {
        if (!bracketedHost.endsWith("]")) {
            return INVALID;
        }
        String literal = bracketedHost.substring(1, bracketedHost.length() - 1);
        if (!literal.contains(":")) {
            return INVALID; // guarantees getByName below never performs a DNS lookup
        }
        InetAddress address;
        try {
            address = InetAddress.getByName(literal);
        } catch (UnknownHostException e) {
            return INVALID;
        }
        byte[] b = address.getAddress();
        if (b.length == 4) { // IPv4-mapped / compatible addresses collapse to IPv4
            return isBlockedIpv4(new long[]{b[0] & 255, b[1] & 255, b[2] & 255, b[3] & 255}) ? LOCAL_HOST : null;
        }
        if (embedsIpv4(b)) { // NAT64 (64:ff9b::/96) and deprecated IPv4-compatible (::a.b.c.d)
            return isBlockedIpv4(new long[]{b[12] & 255, b[13] & 255, b[14] & 255, b[15] & 255}) ? LOCAL_HOST : null;
        }
        boolean uniqueLocal = (b[0] & 0xFE) == 0xFC; // fc00::/7
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress() || uniqueLocal) {
            return LOCAL_HOST;
        }
        return null;
    }

    /** True if the last 4 bytes of this IPv6 address are an IPv4 address that must be checked instead. */
    private static boolean embedsIpv4(byte[] b) {
        boolean nat64Prefix = b[0] == 0x00 && b[1] == 0x64 && (b[2] & 255) == 0xFF && (b[3] & 255) == 0x9B;
        for (int i = nat64Prefix ? 4 : 0; i < 12; i++) { // the bytes between prefix and IPv4 part must be zero
            if (b[i] != 0) {
                return false;
            }
        }
        return true;
    }

    // --- IPv4 ---------------------------------------------------------------

    /** URL-standard rule: a host whose last label is a number is an IPv4 address, not a name. */
    private static boolean endsInNumber(String host) {
        String last = host.substring(host.lastIndexOf('.') + 1);
        return last.matches("[0-9]+") || last.matches("0[xX][0-9a-fA-F]*");
    }

    /**
     * Parses 1-4 dot-separated parts, each decimal, octal (leading 0) or hex
     * (0x). The last part fills all remaining bytes. Returns the four octets,
     * or null if the host is not a valid IPv4 spelling.
     */
    private static long[] parseIpv4(String host) {
        String[] parts = host.split("\\.", -1);
        if (parts.length > 4) {
            return null;
        }
        long[] numbers = new long[parts.length];
        for (int i = 0; i < parts.length; i++) {
            Long n = parsePart(parts[i]);
            if (n == null) {
                return null;
            }
            numbers[i] = n;
        }
        for (int i = 0; i < numbers.length - 1; i++) {
            if (numbers[i] > 255) {
                return null;
            }
        }
        long limit = 1L << (8 * (5 - parts.length)); // last part must fit in the remaining bytes
        if (numbers[numbers.length - 1] >= limit) {
            return null;
        }
        long value = numbers[numbers.length - 1];
        for (int i = 0; i < numbers.length - 1; i++) {
            value += numbers[i] << (8 * (3 - i));
        }
        return new long[]{(value >> 24) & 255, (value >> 16) & 255, (value >> 8) & 255, value & 255};
    }

    private static Long parsePart(String part) {
        if (part.isEmpty() || part.length() > 12) {
            return null;
        }
        try {
            if (part.startsWith("0x") || part.startsWith("0X")) {
                String digits = part.substring(2);
                return digits.isEmpty() ? 0L : Long.parseLong(digits, 16);
            }
            if (part.length() > 1 && part.startsWith("0")) {
                return Long.parseLong(part.substring(1), 8);
            }
            return Long.parseLong(part, 10);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean isBlockedIpv4(long[] o) {
        long ip = (o[0] << 24) | (o[1] << 16) | (o[2] << 8) | o[3];
        return inRange(ip, 0, 0, 8)              // "this network"
                || inRange(ip, 10, 0, 8)         // private
                || inRange(ip, 100, 64, 10)      // carrier-grade NAT
                || inRange(ip, 127, 0, 8)        // loopback
                || inRange(ip, 169, 254, 16)     // link-local, incl. cloud metadata
                || inRange(ip, 172, 16, 12)      // private
                || inRange(ip, 192, 0, 24)       // IETF protocol assignments
                || inRange(ip, 192, 168, 16)     // private
                || inRange(ip, 198, 18, 15)      // benchmarking
                || ip >= (224L << 24);           // multicast, reserved, broadcast
    }

    private static boolean inRange(long ip, int a, int b, int prefixBits) {
        long base = ((long) a << 24) | ((long) b << 16);
        long mask = (0xFFFFFFFFL << (32 - prefixBits)) & 0xFFFFFFFFL;
        return (ip & mask) == (base & mask);
    }

    // --- helpers ------------------------------------------------------------

    private static String hostOf(String baseUrl) {
        if (baseUrl == null) {
            return null;
        }
        try {
            return new URI(baseUrl.trim()).getHost();
        } catch (Exception e) {
            return null;
        }
    }

    /** Strips optional user-info and port from an authority; null for IPv6 literals and empty input. */
    private static String hostFromAuthority(String authority) {
        if (authority == null || authority.isBlank()) {
            return null;
        }
        String hostAndPort = authority.substring(authority.lastIndexOf('@') + 1);
        if (hostAndPort.startsWith("[")) {
            return null;
        }
        int colon = hostAndPort.lastIndexOf(':');
        return colon >= 0 ? hostAndPort.substring(0, colon) : hostAndPort;
    }

    private static String normalize(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        return h.endsWith(".") ? h.substring(0, h.length() - 1) : h;
    }
}
