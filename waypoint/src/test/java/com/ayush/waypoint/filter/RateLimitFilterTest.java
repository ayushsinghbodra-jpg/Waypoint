package com.ayush.waypoint.filter;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimitFilterTest {

    private final RateLimitFilter filter = new RateLimitFilter();

    private MockHttpServletResponse hit(String remoteAddr) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/shorturl");
        request.setRemoteAddr(remoteAddr);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        // The chain only records the request if the filter let it through.
        if (chain.getRequest() != null) {
            response.setStatus(200);
        }
        return response;
    }

    @Test
    void allowsRequestsUpToTheCapacity() throws Exception {
        for (int i = 0; i < 10; i++) {
            assertThat(hit("192.0.2.1").getStatus()).as("request %d", i + 1).isEqualTo(200);
        }
    }

    @Test
    void rejectsTheRequestAfterCapacityWithA429JsonBody() throws Exception {
        for (int i = 0; i < 10; i++) {
            hit("192.0.2.2");
        }

        MockHttpServletResponse rejected = hit("192.0.2.2");

        assertThat(rejected.getStatus()).isEqualTo(429);
        assertThat(rejected.getContentType()).startsWith("application/json");
        assertThat(rejected.getContentAsString())
                .contains("\"success\":false")
                .contains("Rate limit exceeded");
    }

    @Test
    void limitsEachClientIndependently() throws Exception {
        for (int i = 0; i < 10; i++) {
            hit("192.0.2.3");
        }

        assertThat(hit("192.0.2.3").getStatus()).isEqualTo(429);
        assertThat(hit("192.0.2.4").getStatus()).isEqualTo(200);
    }
}
