package com.example.urlshortener.portal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class KeyFilesTest {

    @Test
    void fileNamesAreSafe() {
        assertThat(KeyFiles.fileName("Checkout Service")).isEqualTo("trimme-checkout-service.env");
        assertThat(KeyFiles.fileName("../..")).isEqualTo("trimme-key.env");
    }

    @Test
    void timesAreShownInUtc() {
        assertThat(new PortalFormat().time(Instant.parse("2026-12-20T10:05:00Z"))).isEqualTo("2026-12-20 10:05 UTC");
        assertThat(new PortalFormat().time(null)).isEmpty();
    }
}
