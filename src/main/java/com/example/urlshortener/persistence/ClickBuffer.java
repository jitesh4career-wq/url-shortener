package com.example.urlshortener.persistence;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/** Pending click counts in Redis. Rotation moves the pending hash into a numbered batch in one atomic script. */
@Component
public class ClickBuffer {

    private static final String PENDING = "{clicks}:pending";
    private static final String BATCHES = "{clicks}:batches";
    private static final String BATCH_PREFIX = "{clicks}:batch:";
    private static final DefaultRedisScript<String> ROTATE = new DefaultRedisScript<>(
            "if redis.call('EXISTS', KEYS[1]) == 0 then return false end "
                    + "redis.call('RENAME', KEYS[1], KEYS[3]) "
                    + "redis.call('SADD', KEYS[2], ARGV[1]) "
                    + "return ARGV[1]", String.class);

    private final StringRedisTemplate redis;

    public ClickBuffer(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public void increment(String code) {
        redis.opsForHash().increment(PENDING, code, 1L);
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
