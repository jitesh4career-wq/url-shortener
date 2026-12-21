package com.example.urlshortener;

import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Starts one throwaway Redis per JVM for every Spring test, including the human-owned acceptance suite that cannot
 * import configuration. PostgreSQL comes from the jdbc:tc URL in application.properties. A test that sets
 * {@code test.redis.unreachable=true} keeps its own (unreachable) Redis address instead.
 */
public class RedisContainerInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    private static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:8"))
            .withExposedPorts(6379);

    static {
        REDIS.start();
    }

    /** Freezes Redis (connected but not answering), so commands time out and run late when it is resumed. */
    static void pauseRedis() {
        REDIS.getDockerClient().pauseContainerCmd(REDIS.getContainerId()).exec();
    }

    static void resumeRedis() {
        REDIS.getDockerClient().unpauseContainerCmd(REDIS.getContainerId()).exec();
    }

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        if (context.getEnvironment().getProperty("test.redis.unreachable", Boolean.class, false)) {
            return;
        }
        TestPropertyValues.of("spring.data.redis.host=" + REDIS.getHost(),
                "spring.data.redis.port=" + REDIS.getMappedPort(6379)).applyTo(context);
    }
}
