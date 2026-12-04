package com.ayush.waypoint.repository;

import com.ayush.waypoint.domain.ShortUrl;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;

public interface ShortUrlRepository extends JpaRepository<ShortUrl, Long> {

    Optional<ShortUrl> findByCode(String code);

    @Query(value = "SELECT nextval('seq')", nativeQuery = true)
    Long nextId();

    @Transactional
    @Modifying
    @Query("UPDATE ShortUrl s SET s.count = s.count + 1 WHERE s.id = :id")
    void incrementCount(@Param("id") Long id);

    /** Adds {@code clicks} to the stored count in one statement. Returns rows updated (0 if the link is gone). */
    @Transactional
    @Modifying
    @Query("UPDATE ShortUrl s SET s.count = s.count + :clicks WHERE s.id = :id")
    int addClicks(@Param("id") Long id, @Param("clicks") long clicks);

    /** Atomically marks a one-time link as used. Returns 1 for the single caller that wins, 0 for everyone else. */
    @Transactional
    @Modifying
    @Query("UPDATE ShortUrl s SET s.consumedAt = :now WHERE s.id = :id AND s.consumedAt IS NULL")
    int consume(@Param("id") Long id, @Param("now") Instant now);

    /** An owner's links, newest first (the sort comes from the Pageable). {@code pattern} is a lower-case LIKE pattern. */
    @Query("""
            SELECT s FROM ShortUrl s
            WHERE s.ownerId = :owner
              AND (LOWER(s.code) LIKE :pattern ESCAPE '\\' OR LOWER(s.url) LIKE :pattern ESCAPE '\\')
            """)
    Page<ShortUrl> search(@Param("owner") Long owner, @Param("pattern") String pattern, Pageable pageable);

    long countByOwnerId(Long ownerId);

    @Query("SELECT COALESCE(SUM(s.count), 0) FROM ShortUrl s WHERE s.ownerId = :owner")
    long totalClicks(@Param("owner") Long owner);

    /** Links that can still be followed: not expired and not used up. */
    @Query("""
            SELECT COUNT(s) FROM ShortUrl s
            WHERE s.ownerId = :owner AND s.consumedAt IS NULL AND (s.expiresAt IS NULL OR s.expiresAt > :now)
            """)
    long countActive(@Param("owner") Long owner, @Param("now") Instant now);

    @Query("SELECT COUNT(s) FROM ShortUrl s WHERE s.ownerId = :owner AND s.expiresAt IS NOT NULL AND s.expiresAt <= :now")
    long countExpired(@Param("owner") Long owner, @Param("now") Instant now);

    boolean existsByCode(String code);
}
