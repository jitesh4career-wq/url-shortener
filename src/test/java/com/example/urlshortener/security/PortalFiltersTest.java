package com.example.urlshortener.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.urlshortener.config.AppProperties;
import com.example.urlshortener.config.PortalProperties;
import com.example.urlshortener.domain.Role;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PortalFiltersTest {

    @Test
    void onlyThePasswordPageAndLogoutAreOpenBeforeThePasswordIsChanged() {
        assertThat(MustChangePasswordFilter.allowed("/admin/password")).isTrue();
        assertThat(MustChangePasswordFilter.allowed("/admin/logout")).isTrue();
        assertThat(MustChangePasswordFilter.allowed("/admin/keys")).isFalse();
    }

    @Test
    void swaggerPathsAreRecognised() {
        assertThat(SandboxDocsFilter.isDocsPath("/swagger-ui.html")).isTrue();
        assertThat(SandboxDocsFilter.isDocsPath("/swagger-ui/index.html")).isTrue();
        assertThat(SandboxDocsFilter.isDocsPath("/v3/api-docs")).isTrue();
        assertThat(SandboxDocsFilter.isDocsPath("/abc1234")).isFalse();
    }

    @Test
    void guestsAreOnlyEverEnabledInTheSandbox() {
        PortalProperties portal = new PortalProperties(new PortalProperties.Admin("", ""), new PortalProperties.Accounts("admin123"),
                new PortalProperties.Keys(Duration.ofDays(7)), new PortalProperties.Guest(true, Duration.ofHours(2), 1, 20, 10, ""));
        assertThat(portal.guestsEnabled(new AppProperties("sandbox", "http://localhost:8080"))).isTrue();
        assertThat(portal.guestsEnabled(new AppProperties("prod", "https://trimme.test"))).isFalse();
    }

    @Test
    void portalUserHidesItsPasswordAfterSignIn() {
        PortalUser user = new PortalUser(UUID.randomUUID(), "a@b.test", Role.CLIENT, "hash", true, false, true, null);
        user.eraseCredentials();
        assertThat(user.getPassword()).isNull();
        assertThat(user.withPasswordChanged().mustChangePassword()).isFalse();
        assertThat(user.getAuthorities()).extracting(Object::toString).containsExactly("ROLE_CLIENT");
        PortalUser guest = PortalUser.guest(UUID.randomUUID(), "guest-x", Instant.now());
        assertThat(guest.role()).isEqualTo(Role.GUEST);
        assertThat(guest.toString()).doesNotContain("hash");
    }
}
