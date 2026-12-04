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
 * Behind a trusted proxy (here: the loopback address this test connects from)
 * the real client address from X-Forwarded-For is used for rate limiting.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "short-server.rate-limit.read.capacity=3",
        "server.forward-headers-strategy=native",
        "server.tomcat.remoteip.internal-proxies=127\\.0\\.0\\.1",
})
class RateLimitTrustedProxyIntegrationTest extends AbstractIntegrationTest {

    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newHttpClient();

    private int stats(String forwardedFor) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/shorturl/zzzzzzzzzz/stats"))
                .header("X-Forwarded-For", forwardedFor)
                .build();
        return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    @Test
    void eachRealClientBehindTheProxyGetsItsOwnBucket() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertThat(stats("198.51.100.10")).isEqualTo(404);
        }
        assertThat(stats("198.51.100.10")).as("client A is exhausted").isEqualTo(429);

        assertThat(stats("198.51.100.11")).as("client B is unaffected").isEqualTo(404);
    }

    @Test
    void clientsCannotHideBehindAForgedLeftmostEntry() throws Exception {
        String realClient = "198.51.100.20";
        for (int i = 0; i < 3; i++) {
            assertThat(stats(realClient)).isEqualTo(404);
        }

        // The proxy appends the real peer on the right; anything the client put on
        // the left is ignored, so a forged prefix does not reset the limit.
        assertThat(stats("1.1.1.1, " + realClient)).isEqualTo(429);
    }
}
