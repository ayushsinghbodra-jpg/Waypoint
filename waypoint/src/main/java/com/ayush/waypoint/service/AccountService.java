package com.ayush.waypoint.service;

import com.ayush.waypoint.domain.Owner;
import com.ayush.waypoint.domain.OwnerSession;
import com.ayush.waypoint.exception.EmailTakenException;
import com.ayush.waypoint.exception.UnauthorizedException;
import com.ayush.waypoint.repository.OwnerRepository;
import com.ayush.waypoint.repository.OwnerSessionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;

/** Website accounts: registration, login, and the sessions behind the login cookie. */
@Service
public class AccountService {

    private static final Logger log = LoggerFactory.getLogger(AccountService.class);
    public static final Duration SESSION_TTL = Duration.ofDays(14);

    public record Session(String token, Instant expiresAt) {
    }

    private final OwnerRepository owners;
    private final OwnerSessionRepository sessions;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(10);
    private final SecureRandom random = new SecureRandom();
    /** Checked when an email is unknown, so login takes about as long whether or not the account exists. */
    private final String dummyHash = encoder.encode("not-a-real-password");

    public AccountService(OwnerRepository owners, OwnerSessionRepository sessions) {
        this.owners = owners;
        this.sessions = sessions;
    }

    public Owner register(String name, String email, String password) {
        String normalized = normalizeEmail(email);
        checkPassword(password);
        if (owners.existsByEmailIgnoreCase(normalized)) {
            throw new EmailTakenException("An account with this email already exists");
        }
        try {
            return owners.saveAndFlush(Owner.account(name.trim(), normalized, encoder.encode(password)));
        } catch (DataIntegrityViolationException e) {            // two sign-ups for the same email at once
            throw new EmailTakenException("An account with this email already exists");
        }
    }

    /** Same error for an unknown email and a wrong password, so the form cannot be used to find out who has an account. */
    public Owner login(String email, String password) {
        Owner owner = owners.findByEmailIgnoreCase(normalizeEmail(email)).orElse(null);
        String hash = owner != null && owner.getPasswordHash() != null ? owner.getPasswordHash() : dummyHash;
        boolean matches = encoder.matches(password == null ? "" : password, hash);
        if (owner == null || owner.getPasswordHash() == null || !matches) {
            throw new UnauthorizedException("Invalid email or password");
        }
        return owner;
    }

    public Session startSession(Owner owner) {
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        Instant expires = Instant.now().plus(SESSION_TTL);
        sessions.save(new OwnerSession(OwnerService.hash(token), owner.getId(), expires));
        return new Session(token, expires);
    }

    public Optional<Owner> ownerForSession(String token) {
        if (token == null || token.isBlank() || token.length() > 100) {
            return Optional.empty();
        }
        return sessions.findById(OwnerService.hash(token))
                .filter(s -> s.getExpiresAt().isAfter(Instant.now()))
                .flatMap(s -> owners.findById(s.getOwnerId()));
    }

    public void endSession(String token) {
        if (token != null && !token.isBlank()) {
            sessions.deleteById(OwnerService.hash(token));
        }
    }

    public void endAllSessions(Long ownerId) {
        sessions.deleteAllForOwner(ownerId);
    }

    /** Creates a new API key, replacing any earlier one. The key is returned once; only its hash is stored. */
    public String regenerateApiKey(Owner owner) {
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String apiKey = "wpk_" + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        owner.setApiKeyHash(OwnerService.hash(apiKey));
        owners.save(owner);
        return apiKey;
    }

    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT10M")
    void purgeExpiredSessions() {
        try {
            int removed = sessions.deleteExpired(Instant.now());
            if (removed > 0) {
                log.debug("Removed {} expired sessions", removed);
            }
        } catch (RuntimeException e) {
            log.warn("Could not purge expired sessions: {}", e.getMessage());
        }
    }

    static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    static void checkPassword(String password) {
        if (password == null || password.length() < 8) {
            throw new IllegalArgumentException("Password must be at least 8 characters");
        }
        // BCrypt only looks at the first 72 bytes; refuse longer passwords instead of silently truncating them.
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("Password must be at most 72 bytes long");
        }
    }
}
