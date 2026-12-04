package com.ayush.waypoint.validation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static com.ayush.waypoint.validation.TargetUrlPolicy.*;
import static org.assertj.core.api.Assertions.assertThat;

class TargetUrlPolicyTest {

    private final TargetUrlPolicy policy = new TargetUrlPolicy("waypoint.example.com");

    @ParameterizedTest
    @ValueSource(strings = {
            "https://example.com/a",
            "http://example.com:8080/x?y=1#z",
            "http://example.com./trailing-dot",
            "https://sub.localhost.example.com/not-a-local-name",
            "https://93.184.216.34/",
            "http://11.0.0.1/",
            "http://172.15.255.255/",   // just below 172.16/12
            "http://172.32.0.1/",       // just above 172.16/12
            "http://100.63.255.255/",   // just below 100.64/10
            "https://[2606:4700:4700::1111]/",
    })
    void allowsOrdinaryPublicUrls(String url) {
        assertThat(policy.check(url)).as(url).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "ftp://example.com/file",
            "file:///etc/passwd",
            "javascript:alert(1)",
            "data:text/html,hi",
            "mailto:someone@example.com",
            "//example.com/no-scheme",
    })
    void rejectsNonHttpSchemes(String url) {
        assertThat(policy.check(url)).as(url).isEqualTo(SCHEME);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://localhost/",
            "http://LOCALHOST:8080/",
            "http://foo.localhost/",
            "http://printer.local/",
            "http://db.internal/",
            "http://127.0.0.1/",
            "http://127.1/",                 // short form
            "http://2130706433/",            // 127.0.0.1 as one decimal number
            "http://0x7f.0.0.1/",            // hex
            "http://017700000001/",          // octal
            "http://0/",                     // 0.0.0.0
            "http://10.0.0.5/",
            "http://172.16.0.1/",
            "http://172.31.255.255/",
            "http://192.168.1.1/",
            "http://169.254.169.254/latest/meta-data/",  // cloud metadata endpoint
            "http://100.64.0.1/",
            "http://224.0.0.1/",
            "http://255.255.255.255/",
            "http://[::1]/",
            "http://[::]/",
            "http://[::ffff:127.0.0.1]/",    // IPv4-mapped
            "http://[::127.0.0.1]/",         // IPv4-compatible
            "http://[64:ff9b::7f00:1]/",     // NAT64 wrapping 127.0.0.1
            "http://[fe80::1]/",
            "http://[fc00::1]/",
            "http://[fd12:3456::1]/",
    })
    void rejectsLocalAndPrivateAddresses(String url) {
        assertThat(policy.check(url)).as(url).isEqualTo(LOCAL_HOST);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://waypoint.example.com/r/abc",
            "https://WAYPOINT.example.com./r/abc",
    })
    void rejectsLinksBackToItself(String url) {
        assertThat(policy.check(url)).as(url).isEqualTo(OWN_HOST);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://",
            "http://exa mple.com/",
            "http://999.1.1.1/",       // octet out of range
            "http://1.2.3.4.5/",       // too many parts
            "http://1.2.3.0xZZ/",
            "http://[example]/",
    })
    void rejectsMalformedUrls(String url) {
        assertThat(policy.check(url)).as(url).isEqualTo(INVALID);
    }

    @Test
    void worksWithoutAConfiguredOwnHost() {
        TargetUrlPolicy noOwnHost = new TargetUrlPolicy((String) null);
        assertThat(noOwnHost.check("https://example.com/")).isNull();
    }
}
