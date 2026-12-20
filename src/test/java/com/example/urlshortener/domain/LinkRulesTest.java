package com.example.urlshortener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LinkRulesTest {

    private static final String HOST = "trimme.test";

    @ParameterizedTest
    @ValueSource(strings = {"https://example.com/a?b=1", "HTTP://Example.com", "http://10.0.0.1:8080/x",
        "https://trimme.test.evil.com/", "https://xtrimme.test/"})
    void acceptsNormalWebLinks(String url) {
        assertThat(LinkRules.checkUrl(url, HOST)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "not a url", "ftp://example.com/f", "javascript:alert(1)", "data:text/plain,x",
        "file:///etc/passwd", "//example.com", "https://", "http:///x", "https://user:pass@example.com/",
        "https://example.com/a b", "https://example.com/\u00e9", "https://TRIMME.test/x", "https://trimme.test:8443/x",
        "https://trimme.test./x"})
    void rejectsUnsafeLinks(String url) {
        assertThat(LinkRules.checkUrl(url, HOST)).isNotNull();
    }

    @Test
    void urlLengthBoundaryIs2048() {
        String prefix = "https://example.com/";
        assertThat(LinkRules.checkUrl(prefix + "x".repeat(2048 - prefix.length()), HOST)).isNull();
        assertThat(LinkRules.checkUrl(prefix + "x".repeat(2049 - prefix.length()), HOST)).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "my-link_1", "Sale", "x23456789012345678901234567890xx"})
    void acceptsValidAliases(String alias) {
        assertThat(LinkRules.checkAlias(alias)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ab", "", "has space", "bad/slash", "dot.dot", "api", "ADMIN", "Swagger-UI", "v3",
        "x234567890123456789012345678901234"})
    void rejectsInvalidAliases(String alias) {
        assertThat(LinkRules.checkAlias(alias)).isNotNull();
    }
}
