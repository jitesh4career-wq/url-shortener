package com.example.urlshortener.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

class GuestLimiterTest {

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final GuestLimiter limiter = new GuestLimiter(redis, Clock.fixed(Instant.parse("2026-12-20T10:00:00Z"), ZoneOffset.UTC));

    @Test
    @SuppressWarnings("unchecked")
    void allowsUpToTheRateAndThenLimits() {
        when(redis.execute(any(RedisScript.class), anyList(), anyString())).thenReturn(1L, 2L);
        UUID key = UUID.randomUUID();
        assertThat(limiter.allowCall(key, 1)).isEqualTo(GuestLimiter.Decision.ALLOWED);
        assertThat(limiter.allowCall(key, 1)).isEqualTo(GuestLimiter.Decision.LIMITED);
    }

    @Test
    @SuppressWarnings("unchecked")
    void failsClosedWhenRedisIsDown() {
        when(redis.execute(any(RedisScript.class), anyList(), anyString())).thenThrow(new RedisConnectionFailureException("down"));
        assertThat(limiter.allowCall(UUID.randomUUID(), 1)).isEqualTo(GuestLimiter.Decision.UNAVAILABLE);
        assertThat(limiter.allowSignup("hash", 10)).isFalse();
    }
}
