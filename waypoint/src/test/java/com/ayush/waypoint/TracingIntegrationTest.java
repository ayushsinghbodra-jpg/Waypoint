package com.ayush.waypoint;

import com.ayush.waypoint.support.AbstractIntegrationTest;
import com.jayway.jsonpath.JsonPath;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.SpanProcessor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Spans are captured in memory. The real OTLP exporter is pointed at a dead port on purpose:
 * an unreachable collector must never affect the application.
 */
@Import(TracingIntegrationTest.InMemoryExporter.class)
@SpringBootTest(properties = {
        "management.tracing.sampling.probability=1.0",
        "management.opentelemetry.tracing.export.otlp.endpoint=http://127.0.0.1:1/v1/traces",
})
class TracingIntegrationTest extends AbstractIntegrationTest {

    @TestConfiguration
    static class InMemoryExporter {
        @Bean
        InMemorySpanExporter spanExporter() {
            return InMemorySpanExporter.create();
        }

        @Bean
        SpanProcessor inMemorySpanProcessor(InMemorySpanExporter exporter) {
            return SimpleSpanProcessor.create(exporter);
        }
    }

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String TRACEPARENT = "00-" + TRACE_ID + "-00f067aa0ba902b7-01";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private InMemorySpanExporter exporter;

    @BeforeEach
    void clearSpans() {
        exporter.reset();
    }

    private String createLink() throws Exception {
        String body = mvc.perform(post("/api/shorturl").with(freshClient()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com/traced\"}"))
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.response.code");
    }

    private SpanData span(List<SpanData> spans, String name) {
        return spans.stream().filter(s -> s.getName().equals(name)).findFirst()
                .orElseThrow(() -> new AssertionError("no span named '" + name + "' in " + spans.stream().map(SpanData::getName).toList()));
    }

    private static String attr(SpanData span, String key) {
        return span.getAttributes().get(AttributeKey.stringKey(key));
    }

    @Test
    void aRedirectIsOneTraceWithAResolveSpanUnderTheHttpSpan() throws Exception {
        String code = createLink();
        exporter.reset();

        mvc.perform(get("/r/" + code).header("traceparent", TRACEPARENT).with(freshClient()))
                .andExpect(status().isTemporaryRedirect());

        List<SpanData> spans = exporter.getFinishedSpanItems();
        SpanData http = spans.stream().filter(s -> s.getKind() == SpanKind.SERVER).findFirst().orElseThrow();
        SpanData resolve = span(spans, "resolve link");

        assertThat(http.getName()).contains("/r/{code}");
        assertThat(http.getTraceId()).as("the caller's trace id is continued").isEqualTo(TRACE_ID);
        assertThat(resolve.getTraceId()).isEqualTo(TRACE_ID);
        assertThat(resolve.getParentSpanId()).as("resolve is a child of the HTTP span").isEqualTo(http.getSpanId());
        assertThat(attr(resolve, "outcome")).isEqualTo("found");
        assertThat(attr(resolve, "link.code")).isEqualTo(code);
    }

    @Test
    void theSpanSaysWhetherTheAnswerCameFromTheDatabaseOrTheCache() throws Exception {
        String code = createLink();
        exporter.reset();

        mvc.perform(get("/r/" + code).with(freshClient()));
        String first = attr(span(exporter.getFinishedSpanItems(), "resolve link"), "source");
        exporter.reset();
        mvc.perform(get("/r/" + code).with(freshClient()));
        String second = attr(span(exporter.getFinishedSpanItems(), "resolve link"), "source");

        assertThat(first).isEqualTo("database");
        assertThat(second).isEqualTo("cache");
    }

    @Test
    void anUnknownCodeIsTracedAsNotFound() throws Exception {
        mvc.perform(get("/r/nope-not-here").with(freshClient())).andExpect(status().isNotFound());

        assertThat(attr(span(exporter.getFinishedSpanItems(), "resolve link"), "outcome")).isEqualTo("not_found");
    }

    @Test
    void healthChecksAndMetricScrapesAreNotTraced() throws Exception {
        mvc.perform(get("/actuator/health/liveness"));
        mvc.perform(get("/actuator/prometheus"));

        assertThat(exporter.getFinishedSpanItems()).isEmpty();
    }

    @Test
    void theApplicationKeepsWorkingWhileTheCollectorIsUnreachable() throws Exception {
        // the OTLP exporter in this context points at 127.0.0.1:1, which refuses connections
        String code = createLink();
        for (int i = 0; i < 20; i++) {
            mvc.perform(get("/r/" + code).with(freshClient())).andExpect(status().isTemporaryRedirect());
        }
    }
}
