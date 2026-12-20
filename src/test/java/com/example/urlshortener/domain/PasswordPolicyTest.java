package com.example.urlshortener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PasswordPolicyTest {

    @Test
    void acceptsALongMatchingPassword() {
        assertThat(PasswordPolicy.check("a-long-enough-pass", "a-long-enough-pass", "admin123")).isEmpty();
    }

    @Test
    void refusesShortMismatchedOrTemporaryPasswords() {
        assertThat(PasswordPolicy.check("short", "short", "admin123")).anyMatch(p -> p.contains("12 characters"));
        assertThat(PasswordPolicy.check("a-long-enough-pass", "different-pass-1", "admin123")).anyMatch(p -> p.contains("not the same"));
        assertThat(PasswordPolicy.check("temporary-pass-1", "temporary-pass-1", "temporary-pass-1"))
                .anyMatch(p -> p.contains("temporary"));
        assertThat(PasswordPolicy.check(null, null, "admin123")).hasSize(2);
    }
}
