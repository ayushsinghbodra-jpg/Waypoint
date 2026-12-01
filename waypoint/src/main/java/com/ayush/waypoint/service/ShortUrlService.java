package com.ayush.waypoint.service;

import com.ayush.waypoint.domain.ShortUrl;
import com.ayush.waypoint.exception.NotFoundException;
import com.ayush.waypoint.repository.ShortUrlRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ShortUrlService {

    private static final Logger log = LoggerFactory.getLogger(ShortUrlService.class);
    private final ShortUrlRepository shortUrlRepository;
    private final TransactionTemplate transactionTemplate;
    private final CacheManager cacheManager;
    private final Counter cacheHits;
    private final Counter cacheMisses;

    public ShortUrlService(ShortUrlRepository shortUrlRepository, PlatformTransactionManager transactionManager,
                           CacheManager cacheManager, MeterRegistry registry) {
        this.shortUrlRepository = shortUrlRepository;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.cacheManager = cacheManager;
        this.cacheHits = Counter.builder("waypoint.cache.lookups").tag("result", "hit")
                .description("Redirect target lookups by cache result").register(registry);
        this.cacheMisses = Counter.builder("waypoint.cache.lookups").tag("result", "miss")
                .description("Redirect target lookups by cache result").register(registry);
    }

    /**
     * Returns the short URL for {@code url}, creating it if needed.
     *
     * <p>Two requests for the same new URL can both miss the lookup and both try
     * to insert; the database's unique constraint lets exactly one win. This is
     * deliberately not {@code @Transactional}: the constraint violation surfaces
     * when the insert's transaction ends, so it can only be caught outside that
     * transaction. The loser then reads the winner's row in a fresh transaction.
     */
    public ShortUrl findByOriginalUrl(String url) {
        try {
            return transactionTemplate.execute(status ->
                    shortUrlRepository.findByUrl(url)
                            .orElseGet(() -> shortUrlRepository.saveAndFlush(new ShortUrl(url))));
        } catch (DataIntegrityViolationException e) {
            log.debug("Lost a race creating a short URL; reading the winner's row");
            return shortUrlRepository.findByUrl(url).orElseThrow(() -> e);
        }
    }

    /** Resolves the target URL for an id, through the Redis-backed "urls" cache. */
    public String findById(Long id) {
        Cache cache = cacheManager.getCache("urls");
        if (cache != null) {
            String cached = cache.get(id, String.class);
            if (cached != null) {
                cacheHits.increment();
                return cached;
            }
        }
        cacheMisses.increment();
        log.debug("Cache miss, reading the database for id: {}", id);
        String url = shortUrlRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Invalid short URL id: " + id))
                .getUrl();
        if (cache != null) {
            cache.put(id, url);
        }
        return url;
    }

    @CacheEvict(value = "urls", key = "#id")
    @Transactional
    public void deleteById(Long id) {
        if (!shortUrlRepository.existsById(id)) {
            throw new NotFoundException("Short URL not found with id: " + id);
        }
        shortUrlRepository.deleteById(id);
    }

    @Transactional
    public void increaseCount(Long id) {
        shortUrlRepository.incrementCount(id);
    }

    @Transactional(readOnly = true)
    public ShortUrl findShortUrlById(Long id) {
        return shortUrlRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Invalid short URL id: " + id));
    }
}
