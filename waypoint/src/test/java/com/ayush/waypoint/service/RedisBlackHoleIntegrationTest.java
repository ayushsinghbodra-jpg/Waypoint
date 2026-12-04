package com.ayush.waypoint.service;

import com.ayush.waypoint.config.ConfigProperty;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.TimeoutOptions;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.net.ServerSocket;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The failure that chaos testing found: a Redis that accepts connections but never answers (a frozen
 * process, a network partition). A refused connection fails instantly; this one hangs.
 */
class RedisBlackHoleIntegrationTest {

    @Test
    void aRedisThatNeverAnswersCostsOneTimeoutThenNothing() throws Exception {
        try (ServerSocket blackHole = new ServerSocket(0)) {       // accepts the TCP handshake, never reads or replies
            LettuceClientConfiguration clientConfig = LettuceClientConfiguration.builder()
                    .commandTimeout(Duration.ofMillis(250))
                    .clientOptions(ClientOptions.builder()
                            .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                            .timeoutOptions(TimeoutOptions.enabled()).build())
                    .build();
            LettuceConnectionFactory factory = new LettuceConnectionFactory(
                    new RedisStandaloneConfiguration("127.0.0.1", blackHole.getLocalPort()), clientConfig);
            factory.setValidateConnection(false);
            factory.afterPropertiesSet();
            try {
                SimpleMeterRegistry registry = new SimpleMeterRegistry();
                RedisAvailability availability = new RedisAvailability(registry);
                LinkCache cache = new LinkCache(new StringRedisTemplate(factory), new ConfigProperty(), registry, availability);

                long start = System.nanoTime();
                LinkCache.Lookup first = cache.lookup("abc");
                long firstMillis = Duration.ofNanos(System.nanoTime() - start).toMillis();

                start = System.nanoTime();
                for (int i = 0; i < 1000; i++) {
                    assertThat(cache.lookup("abc").kind()).isEqualTo(LinkCache.Lookup.Kind.MISS);
                }
                long thousandMillis = Duration.ofNanos(System.nanoTime() - start).toMillis();

                assertThat(first.kind()).isEqualTo(LinkCache.Lookup.Kind.MISS);
                assertThat(firstMillis).as("the first call waits for the command timeout, not a minute").isBetween(150L, 3_000L);
                assertThat(availability.isOpen()).isTrue();
                assertThat(thousandMillis).as("1000 further lookups skip Redis entirely").isLessThan(500L);
                assertThat(registry.get("waypoint.cache.errors").counter().count()).isEqualTo(1.0);
                assertThat(registry.get("waypoint.cache.lookups").tag("result", "bypassed").counter().count()).isEqualTo(1000.0);
            } finally {
                factory.destroy();
            }
        }
    }
}
