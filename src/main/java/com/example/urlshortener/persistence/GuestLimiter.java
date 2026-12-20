package com.example.urlshortener.persistence;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Redis counters for guest limits: API calls per second per guest key, and guest sign-ups per hour per hashed IP.
 * One Lua script increments and sets the expiry atomically, so the limits hold across instances.
 */
@Component
public class GuestLimiter {

    /** Outcome of a rate-limit check. */
    public enum Decision { ALLOWED, LIMITED, UNAVAILABLE }

    private static final DefaultRedisScript<Long> INCR_WITH_EXPIRY = new DefaultRedisScript<>("""
            local n = redis.call('INCR', KEYS[1])
            if n == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end
            return n
            """, Long.class);

    private final StringRedisTemplate redis;
    private final Clock clock;

    public GuestLimiter(StringRedisTemplate redis, Clock clock) {
        this.redis = redis;
        this.clock = clock;
    }

    /** At most {@code perSecond} calls per guest key in each second; Redis errors give UNAVAILABLE (fail closed). */
    public Decision allowCall(UUID keyId, int perSecond) {
        String key = "rl:" + keyId + ":" + clock.instant().getEpochSecond();
        try {
            Long count = redis.execute(INCR_WITH_EXPIRY, List.of(key), "2");
            return count != null && count <= perSecond ? Decision.ALLOWED : Decision.LIMITED;
        } catch (RuntimeException e) {
            return Decision.UNAVAILABLE;
        }
    }

    /** At most {@code perHour} guest sign-ups per hashed client IP; refuses when Redis cannot be asked. */
    public boolean allowSignup(String ipHash, int perHour) {
        try {
            Long count = redis.execute(INCR_WITH_EXPIRY, List.of("gs:" + ipHash), "3600");
            return count != null && count <= perHour;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
