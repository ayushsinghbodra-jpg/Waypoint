package com.ayush.waypoint.service;

import com.ayush.waypoint.domain.ShortUrl;
import com.ayush.waypoint.exception.NotFoundException;
import com.ayush.waypoint.repository.ShortUrlRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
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

    public ShortUrlService(ShortUrlRepository shortUrlRepository, PlatformTransactionManager transactionManager) {
        this.shortUrlRepository = shortUrlRepository;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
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

    @Cacheable(value = "urls", key = "#id")
    @Transactional(readOnly = true)
    public String findById(Long id) {
        log.info("Cache MISS — hitting DB for id: {}", id);
        ShortUrl shortUrl = shortUrlRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Invalid short URL id: " + id));
        return shortUrl.getUrl();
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
