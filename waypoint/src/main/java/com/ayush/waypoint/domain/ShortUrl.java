package com.ayush.waypoint.domain;

import jakarta.persistence.*;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.domain.Persistable;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.Instant;
import java.time.LocalDateTime;

/**
 * One short link. The id is allocated by the application (nextval('seq')) so the
 * default code can be derived from it before the row is inserted; that is why
 * this entity implements {@link Persistable} (Spring Data cannot tell "new" from
 * "existing" by looking at a pre-assigned id).
 */
@Entity
@EntityListeners(AuditingEntityListener.class)
public class ShortUrl implements Persistable<Long> {

    @Id
    private Long id;

    @Column(nullable = false, unique = true, length = 32)
    private String code;

    @Column(length = 1000, nullable = false)
    private String url;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private Long count = 0L;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "one_time", nullable = false)
    private boolean oneTime;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    @Column(name = "owner_id")
    private Long ownerId;

    @Transient
    private boolean isNew = true;

    protected ShortUrl() {
    }

    public ShortUrl(Long id, String code, String url, Instant expiresAt, boolean oneTime, Long ownerId) {
        this.id = id;
        this.code = code;
        this.url = url;
        this.expiresAt = expiresAt;
        this.oneTime = oneTime;
        this.ownerId = ownerId;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }

    @Override
    public Long getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    public String getCode() {
        return code;
    }

    public String getUrl() {
        return url;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public Long getCount() {
        return count;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public boolean isOneTime() {
        return oneTime;
    }

    public Instant getConsumedAt() {
        return consumedAt;
    }

    public Long getOwnerId() {
        return ownerId;
    }

    /** Changes where the link points. The code stays the same. */
    public void changeTarget(String newUrl) {
        this.url = newUrl;
    }

    /** Sets or clears (null) the expiry. */
    public void changeExpiry(Instant newExpiry) {
        this.expiresAt = newExpiry;
    }

    public boolean isExpired(Instant now) {
        return expiresAt != null && !expiresAt.isAfter(now);
    }

    public boolean isConsumed() {
        return consumedAt != null;
    }
}
