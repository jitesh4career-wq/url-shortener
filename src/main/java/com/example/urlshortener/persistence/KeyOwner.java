package com.example.urlshortener.persistence;

import com.example.urlshortener.domain.Role;
import java.util.UUID;

/**
 * The owner of a valid API key.
 *
 * @param keyId    key id
 * @param clientId client id
 * @param role     the client's role; GUEST keys are rate limited
 */
public record KeyOwner(UUID keyId, UUID clientId, Role role) {

    public boolean guest() {
        return role == Role.GUEST;
    }
}
