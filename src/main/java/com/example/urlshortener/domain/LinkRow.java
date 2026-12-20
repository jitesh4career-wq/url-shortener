package com.example.urlshortener.domain;

import java.time.Instant;
import java.util.UUID;

/** A stored link. A non-null deletedAt marks a tombstone. */
public record LinkRow(String code, UUID clientId, String url, Instant createdAt, Instant deletedAt, long clickCount,
                      boolean cachePurged) {

    public boolean deleted() {
        return deletedAt != null;
    }
}
