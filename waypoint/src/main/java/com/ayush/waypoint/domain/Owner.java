package com.ayush.waypoint.domain;

import jakarta.persistence.*;

import java.time.Instant;

/**
 * Someone who can create links and later manage them. Either an API-only owner (name + API key,
 * created through the API) or a website account (email + password, optionally with an API key too).
 */
@Entity
public class Owner {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(name = "api_key_hash", unique = true, length = 64)
    private String apiKeyHash;

    @Column(length = 254)
    private String email;

    @Column(name = "password_hash", length = 100)
    private String passwordHash;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected Owner() {
    }

    public Owner(String name, String apiKeyHash) {
        this.name = name;
        this.apiKeyHash = apiKeyHash;
    }

    public static Owner account(String name, String email, String passwordHash) {
        Owner owner = new Owner(name, null);
        owner.email = email;
        owner.passwordHash = passwordHash;
        return owner;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getApiKeyHash() {
        return apiKeyHash;
    }

    public void setApiKeyHash(String apiKeyHash) {
        this.apiKeyHash = apiKeyHash;
    }

    public String getEmail() {
        return email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
