package com.example.urlshortener.config;

import com.example.urlshortener.domain.KeyHasher;
import com.example.urlshortener.persistence.ApiKeyRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** Creates the bootstrap client and its key (stored hashed) when configured, and warms up the Redis connection. */
@Component
public class BootstrapInitializer implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(BootstrapInitializer.class);

    private final ApiKeyRepository keys;
    private final StringRedisTemplate redis;
    private final String environment;
    private final String key;

    public BootstrapInitializer(ApiKeyRepository keys, StringRedisTemplate redis, AppProperties props,
                                @Value("${app.security.bootstrap-client-key:}") String key) {
        props.checkBootstrapKey(key);
        this.keys = keys;
        this.redis = redis;
        this.environment = props.environment();
        this.key = key;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!key.isEmpty()) {
            keys.ensureBootstrap(KeyHasher.sha256Hex(key), environment);
        }
        try {
            redis.hasKey("warmup");
        } catch (RuntimeException e) {
            LOG.warn("Redis is not reachable at start-up; redirects use PostgreSQL until it returns");
        }
    }
}
