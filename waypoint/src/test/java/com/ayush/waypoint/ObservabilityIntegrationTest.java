package com.ayush.waypoint;

import com.ayush.waypoint.support.AbstractIntegrationTest;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Health probes, Prometheus metrics, request ids and structured JSON logs. */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(properties = {
        // Spring's test support turns metric export off; this test needs the real Prometheus registry.
        "management.defaults.metrics.export.enabled=true",
        "management.simple.metrics.export.enabled=false",
        "logging.structured.format.console=ecs",
})
class ObservabilityIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private MockMvc mvc;

    private String scrape() throws Exception {
        return mvc.perform(get("/actuator/prometheus")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void livenessAndReadinessProbesReportUp() throws Exception {
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void prometheusEndpointExposesTheApplicationMetrics() throws Exception {
        String body = mvc.perform(post("/api/shorturl").with(freshClient())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com/metrics\"}"))
                .andReturn().getResponse().getContentAsString();
        String code = ((String) JsonPath.read(body, "$.response.url")).replaceAll(".*/", "");
        mvc.perform(get("/r/" + code).with(freshClient())).andExpect(status().isTemporaryRedirect());
        mvc.perform(get("/r/" + code).with(freshClient())).andExpect(status().isTemporaryRedirect());
        mvc.perform(get("/r/!!!").with(freshClient())).andExpect(status().isNotFound());

        String metrics = scrape();

        assertThat(metrics)
                .contains("waypoint_redirect_seconds_bucket")
                .contains("outcome=\"found\"")
                .contains("outcome=\"not_found\"")
                .contains("waypoint_shorten_requests_total")
                .contains("waypoint_ratelimit_rejected_total")
                .contains("http_server_requests_seconds_bucket")
                .contains("hikaricp_connections_active")
                .contains("jvm_memory_used_bytes")
                .contains("application=\"waypoint\"");
    }

    @Test
    void cacheHitsAndMissesAreCounted() throws Exception {
        String body = mvc.perform(post("/api/shorturl").with(freshClient())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com/cache-metrics\"}"))
                .andReturn().getResponse().getContentAsString();
        String code = ((String) JsonPath.read(body, "$.response.url")).replaceAll(".*/", "");

        mvc.perform(get("/r/" + code).with(freshClient())); // miss, fills the cache
        mvc.perform(get("/r/" + code).with(freshClient())); // hit

        assertThat(scrape()).containsPattern("waypoint_cache_lookups_total\\{[^}]*result=\"hit\"[^}]*\\} [1-9]")
                .containsPattern("waypoint_cache_lookups_total\\{[^}]*result=\"miss\"[^}]*\\} [1-9]");
    }

    @Test
    void everyResponseCarriesARequestId() throws Exception {
        String generated = mvc.perform(get("/actuator/health/liveness")).andReturn().getResponse().getHeader("X-Request-Id");
        assertThat(generated).isNotBlank();

        mvc.perform(get("/actuator/health/liveness").header("X-Request-Id", "client-supplied-42"))
                .andExpect(header().string("X-Request-Id", "client-supplied-42"));
    }

    @Test
    void aSuspiciousRequestIdIsReplacedNotEchoed() throws Exception {
        String evil = "bad id\"},{\"injected\":true";
        String used = mvc.perform(get("/actuator/health/liveness").header("X-Request-Id", evil))
                .andReturn().getResponse().getHeader("X-Request-Id");

        assertThat(used).isNotEqualTo(evil).matches("[A-Za-z0-9-]{36}");
    }

    @Test
    void logsAreJsonAndCarryTheRequestId(CapturedOutput output) throws Exception {
        mvc.perform(get("/r/!!!").header("X-Request-Id", "log-correlation-7").with(freshClient()))
                .andExpect(status().isNotFound());

        String line = output.getAll().lines().filter(l -> l.contains("Short URL not found")).findFirst().orElseThrow();
        assertThat(line).startsWith("{").contains("\"@timestamp\"").contains("log-correlation-7");
    }
}
