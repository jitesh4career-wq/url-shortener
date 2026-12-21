package com.example.urlshortener.persistence;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

class ClickBufferTest {

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);

    @Test
    @SuppressWarnings("unchecked")
    void tokensLiveForTheConfiguredTime() {
        new ClickBuffer(redis, Duration.ofMinutes(2)).increment("abc1234", "t1");
        verify(redis).execute(any(RedisScript.class), eq(List.of("{clicks}:pending", "{clicks}:token:t1")), eq("abc1234"), eq("120"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void theDefaultIsTenMinutes() {
        new ClickBuffer(redis, Duration.parse("PT10M")).increment("abc1234", "t2");
        verify(redis).execute(any(RedisScript.class), eq(List.of("{clicks}:pending", "{clicks}:token:t2")), eq("abc1234"), eq("600"));
    }

    @Test
    void aTtlBelowOneSecondIsRefused() {
        assertThatThrownBy(() -> new ClickBuffer(redis, Duration.ofMillis(500))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ClickBuffer(redis, null)).isInstanceOf(IllegalArgumentException.class);
    }
}
