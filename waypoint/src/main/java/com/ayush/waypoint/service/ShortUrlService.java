package com.ayush.waypoint.service;

import com.ayush.waypoint.domain.ShortUrl;
import com.ayush.waypoint.exception.AliasTakenException;
import com.ayush.waypoint.exception.ForbiddenException;
import com.ayush.waypoint.exception.NotFoundException;
import com.ayush.waypoint.repository.ShortUrlRepository;
import com.ayush.waypoint.utils.UrlShortUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Optional;
import java.util.regex.Pattern;

@Service
public class ShortUrlService {

    private static final Logger log = LoggerFactory.getLogger(ShortUrlService.class);
    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9_-]{1,32}");
    private static final int MAX_CODE_ATTEMPTS = 5;

    public enum Status { FOUND, NOT_FOUND, GONE }

    /** Outcome of following a short code. {@code id} and {@code url} are set only for FOUND. */
    public record Resolution(Status status, Long id, String url) {
        static final Resolution NOT_FOUND = new Resolution(Status.NOT_FOUND, null, null);
        static final Resolution GONE = new Resolution(Status.GONE, null, null);

        static Resolution found(long id, String url) {
            return new Resolution(Status.FOUND, id, url);
        }
    }

    public record CreateCommand(String url, String alias, Instant expiresAt, boolean oneTime, Long ownerId) {
    }

    private final ShortUrlRepository repository;
    private final TransactionTemplate transactions;
    private final LinkCache cache;
    private final UrlShortUtil urlShortUtil;

    public ShortUrlService(ShortUrlRepository repository, PlatformTransactionManager transactionManager,
                           LinkCache cache, UrlShortUtil urlShortUtil) {
        this.repository = repository;
        this.transactions = new TransactionTemplate(transactionManager);
        this.cache = cache;
        this.urlShortUtil = urlShortUtil;
    }

    /**
     * Creates a new link. Every call makes a new code, even for a URL that was
     * shortened before: one URL may have many codes.
     *
     * <p>A custom alias that is already taken is a conflict. A generated code that
     * happens to equal somebody's alias is retried with the next id. Not
     * {@code @Transactional}: the unique-constraint violation surfaces when the
     * insert's transaction ends, so it can only be caught outside it.
     */
    public ShortUrl create(CreateCommand command) {
        String alias = command.alias();
        if (alias != null) {
            AliasPolicy.validate(alias);
        }
        for (int attempt = 0; attempt < MAX_CODE_ATTEMPTS; attempt++) {
            long id = repository.nextId();
            String code = alias != null ? alias : urlShortUtil.encode(id);
            ShortUrl link = new ShortUrl(id, code, command.url(), command.expiresAt(), command.oneTime(), command.ownerId());
            try {
                ShortUrl saved = transactions.execute(status -> repository.saveAndFlush(link));
                cache.evict(code); // clears any stale entry left by a previous link with this code
                return saved;
            } catch (DataIntegrityViolationException e) {
                if (alias != null) {
                    throw new AliasTakenException("Alias is already taken");
                }
                log.debug("Generated code {} collided with an existing code; trying the next id", code);
            }
        }
        throw new IllegalStateException("Could not allocate a unique code");
    }

    /** Follows a code: cache first, then the database. Expired and used-up links are GONE, not NOT_FOUND. */
    public Resolution resolve(String code) {
        if (code == null || !CODE.matcher(code).matches()) {
            return Resolution.NOT_FOUND; // cannot be a code we issued; do not touch Redis or the database
        }
        Instant now = Instant.now();

        Optional<LinkCache.Cached> cached = cache.get(code);
        if (cached.isPresent()) {
            LinkCache.Cached hit = cached.get();
            if (hit.expiresAt() != null && !hit.expiresAt().isAfter(now)) {
                cache.evict(code);
                return Resolution.GONE;
            }
            return Resolution.found(hit.id(), hit.url());
        }

        ShortUrl link = repository.findByCode(code).orElse(null);
        if (link == null) {
            return Resolution.NOT_FOUND;
        }
        if (link.isConsumed() || link.isExpired(now)) {
            return Resolution.GONE;
        }
        if (link.isOneTime()) {
            // The database decides who gets the single use; never cached.
            return repository.consume(link.getId(), now) == 1
                    ? Resolution.found(link.getId(), link.getUrl())
                    : Resolution.GONE;
        }
        cache.put(code, link);
        return Resolution.found(link.getId(), link.getUrl());
    }

    public ShortUrl getByCode(String code) {
        if (code == null || !CODE.matcher(code).matches()) {
            throw new NotFoundException("Short URL not found: " + code);
        }
        return repository.findByCode(code).orElseThrow(() -> new NotFoundException("Short URL not found: " + code));
    }

    /** Deletes a link, but only for the owner who created it. Anonymous links cannot be deleted. */
    public void delete(String code, Long requesterOwnerId) {
        ShortUrl link = getByCode(code);
        if (link.getOwnerId() == null || !link.getOwnerId().equals(requesterOwnerId)) {
            throw new ForbiddenException("You do not own this link");
        }
        transactions.executeWithoutResult(status -> repository.deleteById(link.getId()));
        cache.evict(code);
    }

    @Transactional
    public void increaseCount(Long id) {
        repository.incrementCount(id);
    }
}
