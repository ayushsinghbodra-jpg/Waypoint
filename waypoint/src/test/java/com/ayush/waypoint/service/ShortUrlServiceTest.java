package com.ayush.waypoint.service;

import com.ayush.waypoint.domain.ShortUrl;
import com.ayush.waypoint.exception.AliasTakenException;
import com.ayush.waypoint.exception.ForbiddenException;
import com.ayush.waypoint.exception.NotFoundException;
import com.ayush.waypoint.repository.ShortUrlRepository;
import com.ayush.waypoint.service.ShortUrlService.CreateCommand;
import com.ayush.waypoint.service.ShortUrlService.Resolution;
import com.ayush.waypoint.service.ShortUrlService.Status;
import com.ayush.waypoint.utils.UrlShortUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ShortUrlServiceTest {

    private static final String URL = "https://example.com/target";

    @Mock
    private ShortUrlRepository repository;
    @Mock
    private PlatformTransactionManager transactionManager;
    @Mock
    private LinkCache cache;

    private final UrlShortUtil util = new UrlShortUtil("unit-test-salt");

    private ShortUrlService service() {
        return new ShortUrlService(repository, transactionManager, cache, util, io.micrometer.observation.ObservationRegistry.NOOP);
    }

    private static ShortUrl link(long id, String code, Instant expiresAt, boolean oneTime, Long ownerId) {
        return new ShortUrl(id, code, URL, expiresAt, oneTime, ownerId);
    }

    // --- create -------------------------------------------------------------

    @Test
    void createDerivesTheDefaultCodeFromTheAllocatedId() {
        when(repository.nextId()).thenReturn(100_001L);
        when(repository.saveAndFlush(any(ShortUrl.class))).thenAnswer(i -> i.getArgument(0));

        ShortUrl created = service().create(new CreateCommand(URL, null, null, false, null));

        assertThat(created.getId()).isEqualTo(100_001L);
        assertThat(created.getCode()).isEqualTo(util.encode(100_001L));
        verify(cache).evict(created.getCode());
    }

    @Test
    void createUsesTheCustomAliasAsTheCode() {
        when(repository.nextId()).thenReturn(5L);
        when(repository.saveAndFlush(any(ShortUrl.class))).thenAnswer(i -> i.getArgument(0));

        ShortUrl created = service().create(new CreateCommand(URL, "my-link", null, false, 9L));

        assertThat(created.getCode()).isEqualTo("my-link");
        assertThat(created.getOwnerId()).isEqualTo(9L);
    }

    @Test
    void aTakenAliasIsAConflict() {
        when(repository.nextId()).thenReturn(5L);
        when(repository.saveAndFlush(any(ShortUrl.class))).thenThrow(new DataIntegrityViolationException("dup"));

        assertThatThrownBy(() -> service().create(new CreateCommand(URL, "taken", null, false, null)))
                .isInstanceOf(AliasTakenException.class);
    }

    @Test
    void aReservedAliasIsRejectedBeforeTouchingTheDatabase() {
        assertThatThrownBy(() -> service().create(new CreateCommand(URL, "admin", null, false, null)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("reserved");
        verifyNoInteractions(repository);
    }

    @Test
    void aGeneratedCodeThatCollidesWithAnAliasIsRetriedWithTheNextId() {
        when(repository.nextId()).thenReturn(10L, 11L);
        when(repository.saveAndFlush(any(ShortUrl.class)))
                .thenThrow(new DataIntegrityViolationException("collides with somebody's alias"))
                .thenAnswer(i -> i.getArgument(0));

        ShortUrl created = service().create(new CreateCommand(URL, null, null, false, null));

        assertThat(created.getId()).isEqualTo(11L);
        assertThat(created.getCode()).isEqualTo(util.encode(11L));
    }

    // --- resolve ------------------------------------------------------------

    @Test
    void malformedCodesTouchNeitherRedisNorTheDatabase() {
        assertThat(service().resolve("!!!").status()).isEqualTo(Status.NOT_FOUND);
        assertThat(service().resolve("x".repeat(33)).status()).isEqualTo(Status.NOT_FOUND);
        verifyNoInteractions(repository, cache);
    }

    @Test
    void aCacheHitIsServedWithoutTheDatabase() {
        when(cache.lookup("abc")).thenReturn(LinkCache.Lookup.hit(new LinkCache.Cached(7, URL, null)));

        Resolution r = service().resolve("abc");

        assertThat(r.status()).isEqualTo(Status.FOUND);
        assertThat(r.id()).isEqualTo(7L);
        assertThat(r.url()).isEqualTo(URL);
        verifyNoInteractions(repository);
    }

    @Test
    void aCachedLinkThatHasExpiredIsGoneAndEvicted() {
        Instant past = Instant.now().minus(1, ChronoUnit.MINUTES);
        when(cache.lookup("abc")).thenReturn(LinkCache.Lookup.hit(new LinkCache.Cached(7, URL, past)));

        assertThat(service().resolve("abc").status()).isEqualTo(Status.GONE);
        verify(cache).evict("abc");
    }

    @Test
    void anUnknownCodeIsNotFound() {
        when(cache.lookup("nope")).thenReturn(LinkCache.Lookup.miss());
        when(repository.findByCode("nope")).thenReturn(Optional.empty());

        assertThat(service().resolve("nope").status()).isEqualTo(Status.NOT_FOUND);
        verify(cache).putMissing("nope"); // remembered so repeated misses stop reaching the database
    }

    @Test
    void aRememberedMissIsAnsweredWithoutTheDatabase() {
        when(cache.lookup("nope")).thenReturn(LinkCache.Lookup.knownMissing());

        assertThat(service().resolve("nope").status()).isEqualTo(Status.NOT_FOUND);
        verifyNoInteractions(repository);
    }

    @Test
    void aDatabaseHitIsCachedAndServed() {
        ShortUrl found = link(7, "abc", null, false, null);
        when(cache.lookup("abc")).thenReturn(LinkCache.Lookup.miss());
        when(repository.findByCode("abc")).thenReturn(Optional.of(found));

        Resolution r = service().resolve("abc");

        assertThat(r.status()).isEqualTo(Status.FOUND);
        verify(cache).put("abc", found);
    }

    @Test
    void anExpiredLinkIsGoneAndNotCached() {
        ShortUrl expired = link(7, "abc", Instant.now().minus(1, ChronoUnit.SECONDS), false, null);
        when(cache.lookup("abc")).thenReturn(LinkCache.Lookup.miss());
        when(repository.findByCode("abc")).thenReturn(Optional.of(expired));

        assertThat(service().resolve("abc").status()).isEqualTo(Status.GONE);
        verify(cache, never()).put(any(), any());
    }

    @Test
    void aUsedUpOneTimeLinkIsGone() {
        ShortUrl used = link(7, "abc", null, true, null);
        ReflectionTestUtils.setField(used, "consumedAt", Instant.now());
        when(cache.lookup("abc")).thenReturn(LinkCache.Lookup.miss());
        when(repository.findByCode("abc")).thenReturn(Optional.of(used));

        assertThat(service().resolve("abc").status()).isEqualTo(Status.GONE);
        verify(repository, never()).consume(anyLong(), any());
    }

    @Test
    void theFirstVisitToAOneTimeLinkClaimsItAndIsNeverCached() {
        ShortUrl once = link(7, "abc", null, true, null);
        when(cache.lookup("abc")).thenReturn(LinkCache.Lookup.miss());
        when(repository.findByCode("abc")).thenReturn(Optional.of(once));
        when(repository.consume(eq(7L), any())).thenReturn(1);

        assertThat(service().resolve("abc").status()).isEqualTo(Status.FOUND);
        verify(cache, never()).put(any(), any());
    }

    @Test
    void aLostRaceForAOneTimeLinkIsGone() {
        ShortUrl once = link(7, "abc", null, true, null);
        when(cache.lookup("abc")).thenReturn(LinkCache.Lookup.miss());
        when(repository.findByCode("abc")).thenReturn(Optional.of(once));
        when(repository.consume(eq(7L), any())).thenReturn(0);

        assertThat(service().resolve("abc").status()).isEqualTo(Status.GONE);
    }

    // --- delete -------------------------------------------------------------

    @Test
    void theOwnerCanDeleteAndTheCacheEntryIsEvicted() {
        when(repository.findByCode("abc")).thenReturn(Optional.of(link(7, "abc", null, false, 3L)));

        service().delete("abc", 3L);

        verify(repository).deleteById(7L);
        verify(cache).evict("abc");
    }

    @Test
    void someoneElseCannotDelete() {
        when(repository.findByCode("abc")).thenReturn(Optional.of(link(7, "abc", null, false, 3L)));

        assertThatThrownBy(() -> service().delete("abc", 4L)).isInstanceOf(ForbiddenException.class);
        verify(repository, never()).deleteById(anyLong());
    }

    @Test
    void anonymousLinksCannotBeDeletedByAnyone() {
        when(repository.findByCode("abc")).thenReturn(Optional.of(link(7, "abc", null, false, null)));

        assertThatThrownBy(() -> service().delete("abc", 4L)).isInstanceOf(ForbiddenException.class);
    }

    @Test
    void deletingAnUnknownLinkIsNotFound() {
        when(repository.findByCode("abc")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().delete("abc", 4L)).isInstanceOf(NotFoundException.class);
    }
}
