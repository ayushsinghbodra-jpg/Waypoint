package com.ayush.waypoint.data;

import com.ayush.waypoint.validation.AllowedTargetUrl;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.URL;

import java.time.Instant;

public class ShortUrlDto {
    public static class Req {
        @NotEmpty(message = "Url must be not empty")
        @Size(max = 1000, message = "Url length must be under 1000")
        @URL(message = "Url is invalid")
        @AllowedTargetUrl
        private String url;

        /** Optional custom code, 3-32 characters of letters, digits, '-' and '_'. */
        @Pattern(regexp = "[A-Za-z0-9_-]{3,32}", message = "Alias must be 3-32 characters: letters, digits, '-' or '_'")
        private String alias;

        /** Optional expiry (ISO-8601 instant, e.g. 2030-01-01T00:00:00Z). */
        @Future(message = "expiresAt must be in the future")
        private Instant expiresAt;

        /** Optional: the link works exactly once. */
        private Boolean oneTime;

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }

        public String getAlias() {
            return alias;
        }

        public void setAlias(String alias) {
            this.alias = alias;
        }

        public Instant getExpiresAt() {
            return expiresAt;
        }

        public void setExpiresAt(Instant expiresAt) {
            this.expiresAt = expiresAt;
        }

        public Boolean getOneTime() {
            return oneTime;
        }

        public void setOneTime(Boolean oneTime) {
            this.oneTime = oneTime;
        }
    }

    public static class Res {
        private final String url;
        private final String code;
        private final Instant expiresAt;
        private final boolean oneTime;

        public Res(String url, String code, Instant expiresAt, boolean oneTime) {
            this.url = url;
            this.code = code;
            this.expiresAt = expiresAt;
            this.oneTime = oneTime;
        }

        public String getUrl() {
            return url;
        }

        public String getCode() {
            return code;
        }

        public Instant getExpiresAt() {
            return expiresAt;
        }

        public boolean isOneTime() {
            return oneTime;
        }
    }

    public static class StatsRes {
        private final Long count;
        private final Instant expiresAt;
        private final boolean oneTime;
        private final boolean consumed;

        public StatsRes(Long count, Instant expiresAt, boolean oneTime, boolean consumed) {
            this.count = count;
            this.expiresAt = expiresAt;
            this.oneTime = oneTime;
            this.consumed = consumed;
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

        public boolean isConsumed() {
            return consumed;
        }
    }

    public static class OwnerReq {
        @NotBlank(message = "Name must not be blank")
        @Size(max = 100, message = "Name length must be under 100")
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class OwnerRes {
        private final Long id;
        private final String name;
        private final String apiKey;

        public OwnerRes(Long id, String name, String apiKey) {
            this.id = id;
            this.name = name;
            this.apiKey = apiKey;
        }

        public Long getId() {
            return id;
        }

        public String getName() {
            return name;
        }

        /** Shown once, at registration. It is not stored and cannot be recovered. */
        public String getApiKey() {
            return apiKey;
        }
    }
}
