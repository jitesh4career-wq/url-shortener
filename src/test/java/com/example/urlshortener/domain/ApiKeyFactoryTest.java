package com.example.urlshortener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ApiKeyFactoryTest {

    private final ApiKeyFactory factory = new ApiKeyFactory();

    @Test
    void keysHaveThePrefixRandomPartHashAndLastFour() {
        NewKey key = factory.create("tm_test_");
        assertThat(key.plainKey()).matches("tm_test_[A-Za-z0-9]{32}");
        assertThat(key.hash()).isEqualTo(KeyHasher.sha256Hex(key.plainKey()));
        assertThat(key.last4()).isEqualTo(key.plainKey().substring(key.plainKey().length() - 4));
        assertThat(key.toString()).doesNotContain(key.plainKey());
    }

    @Test
    void keysAreDifferentEachTime() {
        assertThat(factory.create("tm_test_").plainKey()).isNotEqualTo(factory.create("tm_test_").plainKey());
        assertThat(factory.randomToken(10)).matches("[A-Za-z0-9]{10}");
    }
}
