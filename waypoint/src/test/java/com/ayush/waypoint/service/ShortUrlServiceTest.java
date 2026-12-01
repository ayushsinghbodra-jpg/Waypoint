package com.ayush.waypoint.service;

import com.ayush.waypoint.domain.ShortUrl;
import com.ayush.waypoint.exception.NotFoundException;
import com.ayush.waypoint.repository.ShortUrlRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.cache.CacheManager;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ShortUrlServiceTest {

    @Mock
    private ShortUrlRepository shortUrlRepository;

    @Mock
    private PlatformTransactionManager transactionManager;

    @Mock
    private CacheManager cacheManager;

    @Spy
    private MeterRegistry registry = new SimpleMeterRegistry();

    @InjectMocks
    private ShortUrlService shortUrlService;

    private final String originalUrl = "https://example.com/test";

    @Test
    void findByOriginalUrlShouldSaveOnlyOnceWhenCalledTwiceWithSameUrl() {
        ShortUrl existing = new ShortUrl(originalUrl);
        when(shortUrlRepository.findByUrl(originalUrl)).thenReturn(Optional.empty()).thenReturn(Optional.of(existing));
        when(shortUrlRepository.saveAndFlush(any(ShortUrl.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ShortUrl firstCall = shortUrlService.findByOriginalUrl(originalUrl);
        ShortUrl secondCall = shortUrlService.findByOriginalUrl(originalUrl);

        assertNotNull(firstCall);
        assertNotNull(secondCall);
        assertEquals(firstCall.getUrl(), secondCall.getUrl(), "Both results should refer to the same original URL");
        verify(shortUrlRepository, times(2)).findByUrl(originalUrl);
        verify(shortUrlRepository, times(1)).saveAndFlush(any(ShortUrl.class));
        verifyNoMoreInteractions(shortUrlRepository);
    }

    @Test
    void findByOriginalUrlReadsTheWinnersRowWhenItLosesTheInsertRace() {
        ShortUrl winner = new ShortUrl(originalUrl);
        when(shortUrlRepository.findByUrl(originalUrl))
                .thenReturn(Optional.empty())      // initial lookup misses
                .thenReturn(Optional.of(winner));  // re-read after the conflict
        when(shortUrlRepository.saveAndFlush(any(ShortUrl.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key"));

        ShortUrl result = shortUrlService.findByOriginalUrl(originalUrl);

        assertSame(winner, result);
    }

    @Test
    void findByOriginalUrlRethrowsWhenTheConflictingRowCannotBeFound() {
        DataIntegrityViolationException conflict = new DataIntegrityViolationException("duplicate key");
        when(shortUrlRepository.findByUrl(originalUrl)).thenReturn(Optional.empty());
        when(shortUrlRepository.saveAndFlush(any(ShortUrl.class))).thenThrow(conflict);

        DataIntegrityViolationException thrown = assertThrows(DataIntegrityViolationException.class,
                () -> shortUrlService.findByOriginalUrl(originalUrl));

        assertSame(conflict, thrown);
    }

    @Test
    void findByIdThrowsNotFoundExceptionWhenMissing() {
        when(shortUrlRepository.findById(eq(42L))).thenReturn(Optional.empty());

        NotFoundException exception = assertThrows(NotFoundException.class,
                () -> shortUrlService.findById(42L));

        assertTrue(exception.getMessage().contains("Invalid short URL id"));
        verify(shortUrlRepository, times(1)).findById(42L);
    }

    @Test
    void increaseCountShouldCallRepositoryIncrementCountOnce() {
        doNothing().when(shortUrlRepository).incrementCount(eq(123L));

        shortUrlService.increaseCount(123L);

        verify(shortUrlRepository, times(1)).incrementCount(123L);
        verifyNoMoreInteractions(shortUrlRepository);
    }
}
