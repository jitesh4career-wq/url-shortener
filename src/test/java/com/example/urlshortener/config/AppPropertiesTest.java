package com.example.urlshortener.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class AppPropertiesTest {

    @Test
    void prodRequiresHttps() {
        assertThatThrownBy(() -> new AppProperties("prod", "http://trimme.test"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatCode(() -> new AppProperties("prod", "https://trimme.test")).doesNotThrowAnyException();
    }

    @Test
    void sandboxAllowsHttpAndRejectsUnknownEnvironment() {
        assertThatCode(() -> new AppProperties("sandbox", "http://localhost:8080")).doesNotThrowAnyException();
        assertThatThrownBy(() -> new AppProperties("staging", "https://x.test"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void bootstrapKeyMustMatchEnvironment() {
        AppProperties prod = new AppProperties("prod", "https://trimme.test");
        assertThatThrownBy(() -> prod.checkBootstrapKey("tm_test_abc")).isInstanceOf(IllegalArgumentException.class);
        assertThatCode(() -> prod.checkBootstrapKey("")).doesNotThrowAnyException();
        AppProperties sandbox = new AppProperties("sandbox", "http://localhost:8080");
        assertThatThrownBy(() -> sandbox.checkBootstrapKey("tm_live_abc")).isInstanceOf(IllegalArgumentException.class);
        assertThatCode(() -> sandbox.checkBootstrapKey("tm_test_abc")).doesNotThrowAnyException();
    }

    @Test
    void baseUrlHelpersNormalise() {
        AppProperties props = new AppProperties("sandbox", "http://TrimMe.test./");
        assertThat(props.publicBaseUrl()).isEqualTo("http://TrimMe.test.");
        assertThat(props.baseHost()).isEqualTo("trimme.test");
        assertThat(props.keyPrefix()).isEqualTo("tm_test_");
    }
}
