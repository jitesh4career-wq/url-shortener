package com.example.urlshortener.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * One client account on the admin page.
 *
 * @param id        client id
 * @param name      team name
 * @param email     sign-in email
 * @param role      ADMIN or CLIENT
 * @param createdAt when it was created
 * @param disabled  true when disabled
 */
public record ClientView(UUID id, String name, String email, Role role, Instant createdAt, boolean disabled) {
}
