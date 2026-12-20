package com.example.urlshortener.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings of the v1b client portal and the guest sandbox. Secrets (the admin's initial password, the IP hash key)
 * come from environment variables and are never logged.
 *
 * @param admin    the first admin account, created at start-up if missing
 * @param accounts accounts created by the admin
 * @param keys     API key management
 * @param guest    guest access to the sandbox
 */
@ConfigurationProperties(prefix = "app")
public record PortalProperties(@DefaultValue Admin admin, @DefaultValue Accounts accounts, @DefaultValue Keys keys,
                               @DefaultValue Guest guest) {

    /**
     * The first admin.
     *
     * @param email           sign-in email; when empty no admin is created
     * @param initialPassword password for the first sign-in, which must then be changed
     */
    public record Admin(@DefaultValue("") String email, @DefaultValue("") String initialPassword) {
    }

    /**
     * Client accounts.
     *
     * @param tempPassword temporary password of new clients, which must be changed at the first sign-in
     */
    public record Accounts(@DefaultValue("admin123") String tempPassword) {
    }

    /**
     * API keys.
     *
     * @param renewOverlap how long the old key keeps working after a renew
     */
    public record Keys(@DefaultValue("P7D") Duration renewOverlap) {
    }

    /**
     * Guest access to the sandbox.
     *
     * @param enabled          guests allowed (only ever in the sandbox)
     * @param ttl              absolute life of the guest key and session
     * @param ratePerSecond    API requests per second per guest key
     * @param maxLinks         links per guest
     * @param signupsPerHour   guest sign-ups per hour per client IP
     * @param ipHashKey        HMAC key for hashing client IPs; a random key per start when empty
     */
    public record Guest(@DefaultValue("true") boolean enabled, @DefaultValue("PT2H") Duration ttl,
                        @DefaultValue("1") int ratePerSecond, @DefaultValue("20") int maxLinks,
                        @DefaultValue("10") int signupsPerHour, @DefaultValue("") String ipHashKey) {
    }

    /** Guests are possible only in the sandbox, whatever the setting says. */
    public boolean guestsEnabled(AppProperties app) {
        return guest.enabled() && "sandbox".equals(app.environment());
    }
}
