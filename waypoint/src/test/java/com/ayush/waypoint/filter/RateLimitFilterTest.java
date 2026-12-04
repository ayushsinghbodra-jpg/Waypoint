package com.ayush.waypoint.filter;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RateLimitFilterTest {

    private final RateLimitFilter filter = new RateLimitFilter(10, Duration.ofMinutes(1));

    private MockHttpServletResponse hit(String remoteAddr, String forwardedFor) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/shorturl");
        request.setRemoteAddr(remoteAddr);
        if (forwardedFor != null) {
            request.addHeader("X-Forwarded-For", forwardedFor);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        // The chain only records the request if the filter let it through.
        if (chain.getRequest() != null) {
            response.setStatus(200);
        }
        return response;
    }

    private MockHttpServletResponse hit(String remoteAddr) throws Exception {
        return hit(remoteAddr, null);
    }

    @Test
    void allowsRequestsUpToTheCapacity() throws Exception {
        for (int i = 0; i < 10; i++) {
            assertThat(hit("192.0.2.1").getStatus()).as("request %d", i + 1).isEqualTo(200);
        }
    }

    @Test
    void rejectsTheRequestAfterCapacityWithA429JsonBodyAndRetryAfter() throws Exception {
        for (int i = 0; i < 10; i++) {
            hit("192.0.2.2");
        }

        MockHttpServletResponse rejected = hit("192.0.2.2");

        assertThat(rejected.getStatus()).isEqualTo(429);
        assertThat(rejected.getContentType()).startsWith("application/json");
        assertThat(rejected.getContentAsString())
                .contains("\"success\":false")
                .contains("Rate limit exceeded");
        assertThat(Long.parseLong(rejected.getHeader("Retry-After"))).isBetween(1L, 61L);
    }

    @Test
    void limitsEachClientIndependently() throws Exception {
        for (int i = 0; i < 10; i++) {
            hit("192.0.2.3");
        }

        assertThat(hit("192.0.2.3").getStatus()).isEqualTo(429);
        assertThat(hit("192.0.2.4").getStatus()).isEqualTo(200);
    }

    @Test
    void ignoresXForwardedForSoItCannotBeUsedToPickABucket() throws Exception {
        for (int i = 0; i < 10; i++) {
            assertThat(hit("192.0.2.5", "203.0.113." + i).getStatus()).isEqualTo(200);
        }

        // Same connection, yet another made-up header value: still the same bucket.
        assertThat(hit("192.0.2.5", "203.0.113.99").getStatus()).isEqualTo(429);
    }

    @Test
    void honoursTheConfiguredCapacity() throws Exception {
        RateLimitFilter strict = new RateLimitFilter(2, Duration.ofMinutes(1));
        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/r/abc");
            request.setRemoteAddr("192.0.2.6");
            strict.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
        }
        MockHttpServletRequest third = new MockHttpServletRequest("GET", "/r/abc");
        third.setRemoteAddr("192.0.2.6");
        MockHttpServletResponse rejected = new MockHttpServletResponse();
        strict.doFilter(third, rejected, new MockFilterChain());

        assertThat(rejected.getStatus()).isEqualTo(429);
    }

    @Test
    void rejectsNonsenseConfiguration() {
        assertThatThrownBy(() -> new RateLimitFilter(0, Duration.ofMinutes(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimitFilter(5, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
