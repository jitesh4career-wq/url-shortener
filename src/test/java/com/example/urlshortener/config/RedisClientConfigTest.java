package com.example.urlshortener.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.SocketOptions;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class RedisClientConfigTest {

    @Test
    void commandsAreRejectedWhileDisconnectedAndBootsOptionsAreKept() {
        ClientOptions.Builder builder = ClientOptions.builder()
                .socketOptions(SocketOptions.builder().connectTimeout(Duration.ofMillis(500)).build());
        new RedisClientConfig().rejectCommandsWhileDisconnected().customize(builder);
        ClientOptions options = builder.build();
        assertThat(options.getDisconnectedBehavior()).isEqualTo(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS);
        assertThat(options.isAutoReconnect()).isTrue();
        assertThat(options.getSocketOptions().getConnectTimeout()).isEqualTo(Duration.ofMillis(500));
    }
}
