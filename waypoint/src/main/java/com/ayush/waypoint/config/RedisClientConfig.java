package com.ayush.waypoint.config;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.TimeoutOptions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientConfigurationBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

/**
 * Makes the main Redis connection fail fast. Lettuce's defaults queue commands while it is reconnecting and
 * wait up to a minute for answers, which turns a Redis outage into a full application outage (see
 * docs/CHAOS.md). With these settings commands are rejected immediately while disconnected and time out
 * quickly when the connection is up but the server is not answering.
 */
@Configuration
public class RedisClientConfig {

    @Bean
    LettuceClientConfigurationBuilderCustomizer failFastRedis() {
        return builder -> builder.clientOptions(ClientOptions.builder()
                .autoReconnect(true)
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .socketOptions(SocketOptions.builder().connectTimeout(Duration.ofMillis(500)).build())
                .timeoutOptions(TimeoutOptions.enabled())
                .build());
    }

    /**
     * With a 250 ms command timeout, the very first connection of a cold JVM (class loading, event loop
     * start-up) can time out. Open it before the application reports ready, retrying a few times, so the
     * first real request does not pay for it. If Redis is simply down this gives up quickly and the
     * application starts anyway: Redis is optional.
     */
    @Bean
    SmartInitializingSingleton warmUpRedisConnection(StringRedisTemplate redis) {
        Logger log = LoggerFactory.getLogger(RedisClientConfig.class);
        return () -> {
            for (int attempt = 1; attempt <= 4; attempt++) {
                try (var connection = redis.getConnectionFactory().getConnection()) {
                    connection.ping();
                    return;
                } catch (RuntimeException e) {
                    log.debug("Redis warm-up attempt {} failed: {}", attempt, e.getMessage());
                    try {
                        Thread.sleep(150);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
            log.warn("Redis did not answer at start-up; continuing without it (requests use the database until it does)");
        };
    }
}
