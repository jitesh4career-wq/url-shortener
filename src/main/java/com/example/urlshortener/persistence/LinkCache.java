package com.example.urlshortener.persistence;

import java.time.Duration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** Redis cache of targets, keyed link:{code}. The value is the URL or the gone marker. */
@Component
public class LinkCache {

    private static final Duration TTL = Duration.ofHours(48);
    private static final String GONE = "~gone";

    private final StringRedisTemplate redis;

    public LinkCache(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public String get(String code) {
        return redis.opsForValue().get(key(code));
    }

    /** Unconditional write, used after create. */
    public void putActive(String code, String url) {
        redis.opsForValue().set(key(code), url, TTL);
    }

    /** Fill on miss: never overwrites a gone marker written by a concurrent delete. */
    public void fillIfAbsent(String code, String value) {
        redis.opsForValue().setIfAbsent(key(code), value, TTL);
    }

    /** Overwrites any cached link with the gone marker. */
    public void putGone(String code) {
        redis.opsForValue().set(key(code), GONE, TTL);
    }

    private static String key(String code) {
        return "link:" + code;
    }
}
