package com.ayush.waypoint.repository;

import com.ayush.waypoint.domain.OwnerSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

public interface OwnerSessionRepository extends JpaRepository<OwnerSession, String> {

    @Transactional
    @Modifying
    @Query("DELETE FROM OwnerSession s WHERE s.ownerId = :ownerId")
    int deleteAllForOwner(@Param("ownerId") Long ownerId);

    @Transactional
    @Modifying
    @Query("DELETE FROM OwnerSession s WHERE s.expiresAt < :now")
    int deleteExpired(@Param("now") Instant now);
}
