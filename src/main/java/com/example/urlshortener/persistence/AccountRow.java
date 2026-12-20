package com.example.urlshortener.persistence;

import com.example.urlshortener.domain.Role;
import java.time.Instant;
import java.util.UUID;

/**
 * A client row with its account columns.
 *
 * @param id                 client id
 * @param email              sign-in email (lower case)
 * @param role               ADMIN, CLIENT or GUEST
 * @param passwordHash       BCrypt hash, or null
 * @param mustChangePassword the temporary password must be replaced first
 * @param lockedUntil        sign-in refused until then, or null
 * @param disabledAt         when the account was disabled, or null
 */
public record AccountRow(UUID id, String email, Role role, String passwordHash, boolean mustChangePassword,
                         Instant lockedUntil, Instant disabledAt) {

    @Override
    public String toString() {
        return "AccountRow[id=" + id + ", role=" + role + "]";
    }
}
