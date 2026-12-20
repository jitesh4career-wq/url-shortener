package com.example.urlshortener.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * One API key as the keys page shows it; never the key itself.
 *
 * @param id         key id
 * @param name       key name, or "(unnamed)" for keys created before the portal
 * @param display    prefix and last four characters
 * @param createdAt  when it was created
 * @param lastUsedAt when it was last used (minute precision), or null
 * @param endsAt     when a renewed key stops working, or null
 * @param status     active, revoked or expired
 */
public record KeyView(UUID id, String name, String display, Instant createdAt, Instant lastUsedAt, Instant endsAt,
                      String status) {

    public boolean active() {
        return "active".equals(status);
    }
}
