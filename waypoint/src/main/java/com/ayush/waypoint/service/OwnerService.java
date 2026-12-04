package com.ayush.waypoint.service;

import com.ayush.waypoint.domain.Owner;
import com.ayush.waypoint.repository.OwnerRepository;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

@Service
public class OwnerService {

    public record Registration(Owner owner, String apiKey) {
    }

    private final OwnerRepository owners;
    private final SecureRandom random = new SecureRandom();

    public OwnerService(OwnerRepository owners) {
        this.owners = owners;
    }

    /** Creates an owner. The API key is returned once; only its SHA-256 is stored. */
    public Registration register(String name) {
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String apiKey = "wpk_" + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        Owner owner = owners.save(new Owner(name.trim(), hash(apiKey)));
        return new Registration(owner, apiKey);
    }

    public Optional<Owner> authenticate(String apiKey) {
        if (apiKey == null || apiKey.isBlank()) {
            return Optional.empty();
        }
        return owners.findByApiKeyHash(hash(apiKey));
    }

    /** Plain SHA-256 is appropriate here: API keys are 256 random bits, not human passwords. */
    static String hash(String apiKey) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(apiKey.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
