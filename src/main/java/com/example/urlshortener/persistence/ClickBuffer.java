package com.example.urlshortener.persistence;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Pending click counts in Redis. Rotation moves the pending hash into a numbered batch in one atomic script. Each
 * increment carries a one-time token: the script counts a click only if its token is new, so a command that Redis runs
 * late (after a client timeout) or that Lettuce resends after a reconnect is never counted twice, and the caller can
 * later ask whether an uncertain increment happened.
 */
@Component
public final class ClickBuffer {

    private static final String PENDING = "{clicks}:pending";
    private static final String BATCHES = "{clicks}:batches";
    private static final String BATCH_PREFIX = "{clicks}:batch:";
    private static final String TOKEN_PREFIX = "{clicks}:token:";
    private static final DefaultRedisScript<Long> INCREMENT_ONCE = new DefaultRedisScript<>(
            "if redis.call('SET', KEYS[2], '1', 'NX', 'EX', ARGV[2]) then "
                    + "return redis.call('HINCRBY', KEYS[1], ARGV[1], 1) end "
                    + "return 0", Long.class);
    private static final DefaultRedisScript<String> ROTATE = new DefaultRedisScript<>(
            "if redis.call('EXISTS', KEYS[1]) == 0 then return false end "
                    + "redis.call('RENAME', KEYS[1], KEYS[3]) "
                    + "redis.call('SADD', KEYS[2], ARGV[1]) "
                    + "return ARGV[1]", String.class);

    private final StringRedisTemplate redis;
    private final String tokenTtlSeconds;

    /**
     * @param tokenTtl how long a click token is remembered ({@code app.clicks.token-ttl}, default 10 minutes): an
     *                 uncertain click is reconciled only if Redis is back within this time; longer means safer counting
     *                 after long outages, shorter means less Redis memory (one key per click while it lives)
     */
    public ClickBuffer(StringRedisTemplate redis, @Value("${app.clicks.token-ttl:PT10M}") Duration tokenTtl) {
        if (tokenTtl == null || tokenTtl.toSeconds() < 1) {
            throw new IllegalArgumentException("app.clicks.token-ttl must be at least 1 second");
        }
        this.redis = redis;
        this.tokenTtlSeconds = String.valueOf(tokenTtl.toSeconds());
    }

    /** Counts one click identified by {@code token}; a repeated token is ignored. */
    public void increment(String code, String token) {
        redis.execute(INCREMENT_ONCE, List.of(PENDING, TOKEN_PREFIX + token), code, tokenTtlSeconds);
    }

    /** Whether the click with this token was counted in Redis; the token is forgotten afterwards. */
    public boolean wasCounted(String token) {
        Boolean deleted = redis.delete(TOKEN_PREFIX + token);
        return Boolean.TRUE.equals(deleted);
    }

    /** Turns the pending counts into a new batch, if there are any. */
    public void rotate() {
        String id = UUID.randomUUID().toString();
        redis.execute(ROTATE, List.of(PENDING, BATCHES, BATCH_PREFIX + id), id);
    }

    public Set<String> batchIds() {
        Set<String> ids = redis.opsForSet().members(BATCHES);
        return ids == null ? Set.of() : ids;
    }

    public Map<String, Long> read(String id) {
        Map<Object, Object> raw = redis.opsForHash().entries(BATCH_PREFIX + id);
        Map<String, Long> counts = new HashMap<>();
        raw.forEach((code, count) -> counts.put(String.valueOf(code), Long.parseLong(String.valueOf(count))));
        return counts;
    }

    public void finish(String id) {
        redis.opsForSet().remove(BATCHES, id);
        redis.delete(BATCH_PREFIX + id);
    }
}
