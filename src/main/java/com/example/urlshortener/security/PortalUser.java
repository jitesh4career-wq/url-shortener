package com.example.urlshortener.security;

import com.example.urlshortener.domain.Role;
import java.io.Serial;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/** The signed-in portal user. The password hash is erased after sign-in. */
public final class PortalUser implements UserDetails, CredentialsContainer {

    @Serial
    private static final long serialVersionUID = 1L;

    private final UUID clientId;
    private final String email;
    private final Role role;
    private String passwordHash;
    private final boolean forcePasswordChange;
    private final boolean locked;
    private final boolean enabled;
    private final Instant guestEndsAt;

    public PortalUser(UUID clientId, String email, Role role, String passwordHash, boolean forcePasswordChange, boolean locked,
                      boolean enabled, Instant guestEndsAt) {
        this.clientId = clientId;
        this.email = email;
        this.role = role;
        this.passwordHash = passwordHash;
        this.forcePasswordChange = forcePasswordChange;
        this.locked = locked;
        this.enabled = enabled;
        this.guestEndsAt = guestEndsAt;
    }

    /** A guest, signed in without a password until its key ends. */
    public static PortalUser guest(UUID clientId, String name, Instant endsAt) {
        return new PortalUser(clientId, name, Role.GUEST, null, false, false, true, endsAt);
    }

    /** The same user after the temporary password was replaced. */
    public PortalUser withPasswordChanged() {
        return new PortalUser(clientId, email, role, null, false, locked, enabled, guestEndsAt);
    }

    public UUID clientId() {
        return clientId;
    }

    public Role role() {
        return role;
    }

    public boolean mustChangePassword() {
        return forcePasswordChange;
    }

    public Instant guestEndsAt() {
        return guestEndsAt;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public String getUsername() {
        return email;
    }

    @Override
    public boolean isAccountNonLocked() {
        return !locked;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public void eraseCredentials() {
        passwordHash = null;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof PortalUser user && user.clientId.equals(clientId);
    }

    @Override
    public int hashCode() {
        return clientId.hashCode();
    }

    @Override
    public String toString() {
        return "PortalUser[" + clientId + ", " + role + "]";
    }
}
