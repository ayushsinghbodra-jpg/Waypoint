package com.ayush.waypoint.filter;

import com.ayush.waypoint.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Default configuration: forwarded headers are not trusted. Runs against real
 * Tomcat because MockMvc bypasses the container's remote-address handling.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "short-server.rate-limit.read.capacity=3",
        "short-server.rate-limit.redirect.capacity=3",
})
class RateLimitUntrustedProxyIntegrationTest extends AbstractIntegrationTest {

    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newHttpClient();

    private int get(String path, String forwardedFor) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (forwardedFor != null) {
            request.header("X-Forwarded-For", forwardedFor);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    @Test
    void forgedXForwardedForCannotEscapeTheLimit() throws Exception {
        for (int i = 0; i < 3; i++) {
            // each request claims to be a different client
            assertThat(get("/api/shorturl/zzzzzzzzzz/stats", "203.0.113." + i)).isEqualTo(404);
        }

        assertThat(get("/api/shorturl/zzzzzzzzzz/stats", "203.0.113.200")).isEqualTo(429);
    }

    @Test
    void redirectEndpointIsRateLimitedToo() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertThat(get("/r/zzzzzzzzzz", null)).isEqualTo(404);
        }

        assertThat(get("/r/zzzzzzzzzz", null)).isEqualTo(429);
    }
}
