package com.ayush.waypoint.service;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class LinkCacheTest {

    private static final Duration BASE = Duration.ofHours(24);
    private final Instant now = Instant.parse("2030-01-01T00:00:00Z");

    @Test
    void linksThatNeverExpireUseTheJitteredBaseTtl() {
        assertThat(LinkCache.ttlFor(BASE, null, now, 1.0)).isEqualTo(BASE);
        assertThat(LinkCache.ttlFor(BASE, null, now, 0.9)).isEqualTo(Duration.ofMinutes(24 * 60 * 9 / 10));
        assertThat(LinkCache.ttlFor(BASE, null, now, 1.1)).isEqualTo(Duration.ofMinutes(Math.round(24 * 60 * 1.1)));
    }

    @Test
    void anEntryNeverOutlivesTheLinkEvenWithJitter() {
        Instant expiresAt = now.plusSeconds(90);
        for (double factor : new double[]{0.9, 1.0, 1.1}) {
            assertThat(LinkCache.ttlFor(BASE, expiresAt, now, factor)).isEqualTo(Duration.ofSeconds(90));
        }
    }

    @Test
    void aFarAwayExpiryIsCappedByTheJitteredBaseTtl() {
        assertThat(LinkCache.ttlFor(BASE, now.plus(Duration.ofDays(30)), now, 1.0)).isEqualTo(BASE);
    }

    @Test
    void anAlreadyExpiredLinkGetsNoTtl() {
        assertThat(LinkCache.ttlFor(BASE, now.minusSeconds(1), now, 1.0).isNegative()).isTrue();
    }

    @Test
    void jitterSpreadsEntriesAcrossAWindowOfPlusOrMinusTenPercent() {
        Duration min = LinkCache.withJitter(BASE, 0.9);
        Duration max = LinkCache.withJitter(BASE, 1.1);
        assertThat(max.minus(min)).isEqualTo(Duration.ofMillis(Math.round(BASE.toMillis() * 0.2)));
    }
}
