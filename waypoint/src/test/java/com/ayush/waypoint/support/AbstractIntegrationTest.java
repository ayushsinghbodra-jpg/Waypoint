package com.ayush.waypoint.support;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Boots the full application against real Postgres and Redis containers.
 * Containers are started once per JVM and shared by every subclass, so the
 * Spring context is cached and tests stay fast. Testcontainers' Ryuk sidecar
 * removes them when the JVM exits.
 */
@SpringBootTest
@AutoConfigureMockMvc
public abstract class AbstractIntegrationTest {

    protected static final String TEST_SALT = "integration-test-salt";

    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"));
    private static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

    static {
        POSTGRES.start();
        REDIS.start();
    }

    @DynamicPropertySource
    static void containerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("short-server.hash-id-salt", () -> TEST_SALT);
        registry.add("short-server.base-url", () -> "http://localhost:8080/");
        // Tests flush explicitly, so the background flusher must not race with their assertions.
        registry.add("short-server.clicks.flush-interval", () -> "PT1H");
    }

    protected static String redisHost() {
        return REDIS.getHost();
    }

    protected static int redisPort() {
        return REDIS.getMappedPort(6379);
    }

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    private RedisConnectionFactory redisConnectionFactory;

    private static final AtomicInteger CLIENT_COUNTER = new AtomicInteger();

    @BeforeEach
    void resetState() {
        jdbc.execute("TRUNCATE TABLE short_url, owner, link_daily_clicks, owner_session");
        try (var connection = redisConnectionFactory.getConnection()) {
            connection.serverCommands().flushAll();
        }
    }

    /**
     * Gives each request its own remote address so the per-client rate limiter
     * (10 requests/minute) does not leak between unrelated tests.
     */
    protected static RequestPostProcessor freshClient() {
        int n = CLIENT_COUNTER.incrementAndGet();
        String address = "10.%d.%d.%d".formatted((n >> 16) & 255, (n >> 8) & 255, n & 255);
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }
}
