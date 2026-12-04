package com.ayush.waypoint.data;

import com.ayush.waypoint.domain.Owner;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;

public class AccountDto {

    public static class RegisterReq {
        @NotBlank(message = "Name must not be blank")
        @Size(max = 100, message = "Name length must be under 100")
        private String name;
        @NotBlank(message = "Email must not be blank")
        @Email(message = "Email is invalid")
        @Size(max = 254, message = "Email is too long")
        private String email;
        @NotBlank(message = "Password must not be blank")
        @Size(min = 8, max = 72, message = "Password must be 8-72 characters")
        private String password;

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email; }
        public String getPassword() { return password; }
        public void setPassword(String password) { this.password = password; }
    }

    public static class LoginReq {
        @NotBlank(message = "Email must not be blank")
        private String email;
        @NotBlank(message = "Password must not be blank")
        private String password;

        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email; }
        public String getPassword() { return password; }
        public void setPassword(String password) { this.password = password; }
    }

    /** What the website is told about the logged-in user. Never includes any hash. */
    public static class UserRes {
        private final Long id;
        private final String name;
        private final String email;
        private final boolean hasApiKey;
        private final Instant createdAt;

        public UserRes(Owner owner) {
            this.id = owner.getId();
            this.name = owner.getName();
            this.email = owner.getEmail();
            this.hasApiKey = owner.getApiKeyHash() != null;
            this.createdAt = owner.getCreatedAt();
        }

        public Long getId() { return id; }
        public String getName() { return name; }
        public String getEmail() { return email; }
        public boolean isHasApiKey() { return hasApiKey; }
        public Instant getCreatedAt() { return createdAt; }
    }

    public static class ApiKeyRes {
        private final String apiKey;

        public ApiKeyRes(String apiKey) {
            this.apiKey = apiKey;
        }

        /** Shown once. It cannot be recovered later, only replaced. */
        public String getApiKey() { return apiKey; }
    }
}
