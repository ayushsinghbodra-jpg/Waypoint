package com.ayush.waypoint.data;

import com.ayush.waypoint.domain.ShortUrl;
import com.ayush.waypoint.validation.AllowedTargetUrl;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.URL;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

/** Shapes used by the dashboard endpoints. */
public class LinkDto {

    /** One row of "my links". */
    public static class Item {
        private final String code;
        private final String shortUrl;
        private final String url;
        private final Instant createdAt;
        private final Instant expiresAt;
        private final boolean oneTime;
        private final boolean consumed;
        private final String status;
        private final long clicks;

        public Item(ShortUrl link, String shortUrl, long clicks, Instant now) {
            this.code = link.getCode();
            this.shortUrl = shortUrl;
            this.url = link.getUrl();
            this.createdAt = link.getCreatedAt() == null ? null : link.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant();
            this.expiresAt = link.getExpiresAt();
            this.oneTime = link.isOneTime();
            this.consumed = link.isConsumed();
            this.status = link.isConsumed() ? "used" : link.isExpired(now) ? "expired" : "active";
            this.clicks = clicks;
        }

        public String getCode() { return code; }
        public String getShortUrl() { return shortUrl; }
        public String getUrl() { return url; }
        public Instant getCreatedAt() { return createdAt; }
        public Instant getExpiresAt() { return expiresAt; }
        public boolean isOneTime() { return oneTime; }
        public boolean isConsumed() { return consumed; }
        public String getStatus() { return status; }
        public long getClicks() { return clicks; }
    }

    public static class Page {
        private final List<Item> items;
        private final int page;
        private final int size;
        private final long totalItems;
        private final int totalPages;

        public Page(List<Item> items, int page, int size, long totalItems, int totalPages) {
            this.items = items;
            this.page = page;
            this.size = size;
            this.totalItems = totalItems;
            this.totalPages = totalPages;
        }

        public List<Item> getItems() { return items; }
        public int getPage() { return page; }
        public int getSize() { return size; }
        public long getTotalItems() { return totalItems; }
        public int getTotalPages() { return totalPages; }
    }

    public static class SummaryRes {
        private final long totalLinks;
        private final long totalClicks;
        private final long activeLinks;
        private final long expiredLinks;

        public SummaryRes(long totalLinks, long totalClicks, long activeLinks, long expiredLinks) {
            this.totalLinks = totalLinks;
            this.totalClicks = totalClicks;
            this.activeLinks = activeLinks;
            this.expiredLinks = expiredLinks;
        }

        public long getTotalLinks() { return totalLinks; }
        public long getTotalClicks() { return totalClicks; }
        public long getActiveLinks() { return activeLinks; }
        public long getExpiredLinks() { return expiredLinks; }
    }

    public static class DayPointRes {
        private final LocalDate day;
        private final long clicks;

        public DayPointRes(LocalDate day, long clicks) {
            this.day = day;
            this.clicks = clicks;
        }

        public LocalDate getDay() { return day; }
        public long getClicks() { return clicks; }
    }

    /** Fields left out are not changed. */
    public static class UpdateReq {
        @Size(max = 1000, message = "Url length must be under 1000")
        @URL(message = "Url is invalid")
        @AllowedTargetUrl
        private String url;

        @Future(message = "expiresAt must be in the future")
        private Instant expiresAt;

        /** true removes the expiry (the link then never expires). */
        private Boolean clearExpiry;

        public String getUrl() { return url; }
        public void setUrl(String url) { this.url = url; }
        public Instant getExpiresAt() { return expiresAt; }
        public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
        public Boolean getClearExpiry() { return clearExpiry; }
        public void setClearExpiry(Boolean clearExpiry) { this.clearExpiry = clearExpiry; }
    }

    public static class AliasRes {
        private final String alias;
        private final boolean available;
        private final String reason;

        public AliasRes(String alias, boolean available, String reason) {
            this.alias = alias;
            this.available = available;
            this.reason = reason;
        }

        public String getAlias() { return alias; }
        public boolean isAvailable() { return available; }
        public String getReason() { return reason; }
    }

    public static class StatusRes {
        private final String status;
        private final java.util.Map<String, String> checks;
        private final String version;
        private final long uptimeSeconds;
        private final long redirectsServed;
        private final long linksCreated;

        public StatusRes(String status, java.util.Map<String, String> checks, String version,
                         long uptimeSeconds, long redirectsServed, long linksCreated) {
            this.status = status;
            this.checks = checks;
            this.version = version;
            this.uptimeSeconds = uptimeSeconds;
            this.redirectsServed = redirectsServed;
            this.linksCreated = linksCreated;
        }

        public String getStatus() { return status; }
        public java.util.Map<String, String> getChecks() { return checks; }
        public String getVersion() { return version; }
        public long getUptimeSeconds() { return uptimeSeconds; }
        public long getRedirectsServed() { return redirectsServed; }
        public long getLinksCreated() { return linksCreated; }
    }
}
