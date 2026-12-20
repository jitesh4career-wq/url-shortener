package com.example.urlshortener.config;

import io.lettuce.core.ClientOptions;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Lettuce rejects commands while Redis is disconnected instead of queueing them. A queued click increment would be
 * replayed after reconnecting, although the click was already counted in PostgreSQL by the fallback, so it would be
 * counted twice. Spring Boot's own options (connect timeout) are kept; only these two settings change.
 */
@Configuration
public class RedisClientConfig {

    @Bean
    public LettuceClientOptionsBuilderCustomizer rejectCommandsWhileDisconnected() {
        return builder -> builder.disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS).autoReconnect(true);
    }
}
