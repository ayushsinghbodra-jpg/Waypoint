package com.ayush.waypoint.service;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class LinkCacheTest {

    private static final Duration BASE = Duration.ofHours(24);
    private final Instant now = Instant.parse("2030-01-01T00:00:00Z");

    @Test
    void linksThatNeverExpireUseTheBaseTtl() {
        assertThat(LinkCache.ttlFor(BASE, null, now)).isEqualTo(BASE);
    }

    @Test
    void anEntryNeverOutlivesTheLink() {
        assertThat(LinkCache.ttlFor(BASE, now.plusSeconds(90), now)).isEqualTo(Duration.ofSeconds(90));
    }

    @Test
    void aFarAwayExpiryIsCappedByTheBaseTtl() {
        assertThat(LinkCache.ttlFor(BASE, now.plus(Duration.ofDays(30)), now)).isEqualTo(BASE);
    }

    @Test
    void anAlreadyExpiredLinkGetsNoTtl() {
        assertThat(LinkCache.ttlFor(BASE, now.minusSeconds(1), now).isNegative()).isTrue();
    }
}
