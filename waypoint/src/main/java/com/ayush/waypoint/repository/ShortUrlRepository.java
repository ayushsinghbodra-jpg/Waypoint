package com.ayush.waypoint.repository;

import com.ayush.waypoint.domain.ShortUrl;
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
}
