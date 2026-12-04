package com.ayush.waypoint.service;

import com.ayush.waypoint.domain.ShortUrl;
import com.ayush.waypoint.exception.AliasTakenException;
import com.ayush.waypoint.exception.ForbiddenException;
import com.ayush.waypoint.exception.NotFoundException;
import com.ayush.waypoint.repository.ShortUrlRepository;
import com.ayush.waypoint.utils.UrlShortUtil;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Locale;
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

    /** Headline numbers for an owner's dashboard. */
    public record Summary(long totalLinks, long totalClicks, long activeLinks, long expiredLinks) {
    }

    private final ShortUrlRepository repository;
    private final TransactionTemplate transactions;
    private final LinkCache cache;
    private final UrlShortUtil urlShortUtil;
    private final ObservationRegistry observations;

    public ShortUrlService(ShortUrlRepository repository, PlatformTransactionManager transactionManager,
                           LinkCache cache, UrlShortUtil urlShortUtil, ObservationRegistry observations) {
        this.observations = observations;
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
        Observation observation = Observation.createNotStarted("waypoint.resolve", observations)
                .contextualName("resolve link")
                .highCardinalityKeyValue("link.code", String.valueOf(code))
                .start();
        try (Observation.Scope ignored = observation.openScope()) {
            Resolution resolution = doResolve(code, observation);
            observation.lowCardinalityKeyValue("outcome", resolution.status().name().toLowerCase());
            return resolution;
        } catch (RuntimeException e) {
            observation.error(e);
            throw e;
        } finally {
            observation.stop();
        }
    }

    /** {@code source} on the span says where the answer came from: none (rejected early), cache, or database. */
    private Resolution doResolve(String code, Observation observation) {
        observation.lowCardinalityKeyValue("source", "none");
        if (code == null || !CODE.matcher(code).matches()) {
            return Resolution.NOT_FOUND; // cannot be a code we issued; do not touch Redis or the database
        }
        Instant now = Instant.now();

        LinkCache.Lookup lookup = cache.lookup(code);
        observation.lowCardinalityKeyValue("source", lookup.kind() == LinkCache.Lookup.Kind.MISS ? "database" : "cache");
        if (lookup.kind() == LinkCache.Lookup.Kind.KNOWN_MISSING) {
            return Resolution.NOT_FOUND;
        }
        if (lookup.kind() == LinkCache.Lookup.Kind.HIT) {
            LinkCache.Cached hit = lookup.cached();
            if (hit.expiresAt() != null && !hit.expiresAt().isAfter(now)) {
                cache.evict(code);
                return Resolution.GONE;
            }
            return Resolution.found(hit.id(), hit.url());
        }

        ShortUrl link = repository.findByCode(code).orElse(null);
        if (link == null) {
            cache.putMissing(code);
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

    /** One page of an owner's links, newest first, optionally filtered by a search text (matches code or URL). */
    public Page<ShortUrl> list(Long ownerId, String query, int page, int size) {
        PageRequest request = PageRequest.of(Math.max(0, page), Math.max(1, Math.min(50, size)),
                Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id")));
        return repository.search(ownerId, likePattern(query), request);
    }

    /** Lower-cased LIKE pattern with the user's own %, _ and \ taken literally. */
    static String likePattern(String query) {
        if (query == null || query.isBlank()) {
            return "%";
        }
        String escaped = query.trim().toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }

    public Summary summary(Long ownerId) {
        Instant now = Instant.now();
        return new Summary(repository.countByOwnerId(ownerId), repository.totalClicks(ownerId),
                repository.countActive(ownerId, now), repository.countExpired(ownerId, now));
    }

    /**
     * Changes where a link points and/or when it expires. The owner only. Setting a future expiry on an
     * expired link brings it back to life. The code never changes.
     */
    public ShortUrl update(String code, Long requesterOwnerId, String newUrl, Instant newExpiry, boolean clearExpiry) {
        ShortUrl link = getByCode(code);
        if (link.getOwnerId() == null || !link.getOwnerId().equals(requesterOwnerId)) {
            throw new ForbiddenException("You do not own this link");
        }
        if (newUrl != null) {
            link.changeTarget(newUrl);
        }
        if (clearExpiry) {
            link.changeExpiry(null);
        } else if (newExpiry != null) {
            link.changeExpiry(newExpiry);
        }
        ShortUrl saved = transactions.execute(status -> repository.save(link));
        cache.evict(code);
        return saved;
    }

    /** Why an alias cannot be used, or null if it is free. Used by the form for live feedback. */
    public String aliasProblem(String alias) {
        try {
            AliasPolicy.validate(alias);
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
        return repository.existsByCode(alias) ? "Alias is already taken" : null;
    }
}
