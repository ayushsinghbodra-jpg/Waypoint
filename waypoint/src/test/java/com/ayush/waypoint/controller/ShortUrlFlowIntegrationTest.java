package com.ayush.waypoint.controller;

import com.ayush.waypoint.support.AbstractIntegrationTest;
import com.ayush.waypoint.utils.UrlShortUtil;
import com.ayush.waypoint.validation.TargetUrlPolicy;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ShortUrlFlowIntegrationTest extends AbstractIntegrationTest {

    private static final String TARGET = "https://example.com/some/long/path?x=1";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UrlShortUtil urlShortUtil;

    private String shorten(String url) throws Exception {
        MvcResult result = mvc.perform(post("/api/shorturl").with(freshClient())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"" + url + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.response.url");
    }

    private static String codeOf(String shortUrl) {
        return shortUrl.substring(shortUrl.lastIndexOf('/') + 1);
    }

    @Test
    void createReturnsShortUrlUnderBaseUrl() throws Exception {
        String shortUrl = shorten(TARGET);

        assertThat(shortUrl).startsWith("http://localhost:8080/r/");
        assertThat(codeOf(shortUrl)).hasSize(10);
    }

    @Test
    void shorteningTheSameUrlTwiceMakesTwoWorkingCodes() throws Exception {
        String first = shorten(TARGET);
        String second = shorten(TARGET);

        assertThat(first).isNotEqualTo(second);
        for (String shortUrl : new String[]{first, second}) {
            mvc.perform(get("/r/" + codeOf(shortUrl)).with(freshClient()))
                    .andExpect(status().isTemporaryRedirect())
                    .andExpect(header().string("Location", TARGET));
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM short_url", Long.class)).isEqualTo(2L);
    }

    @Test
    void createRejectsInvalidUrl() throws Exception {
        mvc.perform(post("/api/shorturl").with(freshClient())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"not a url\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void createRejectsEmptyUrl() throws Exception {
        mvc.perform(post("/api/shorturl").with(freshClient())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void redirectSendsTemporaryRedirectToOriginalUrlAndCountsTheClick() throws Exception {
        String code = codeOf(shorten(TARGET));

        mvc.perform(get("/r/" + code).with(freshClient()))
                .andExpect(status().isTemporaryRedirect())
                .andExpect(header().string("Location", TARGET));
        mvc.perform(get("/r/" + code).with(freshClient()))
                .andExpect(status().isTemporaryRedirect());

        mvc.perform(get("/api/shorturl/" + code + "/stats").with(freshClient()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.response.count").value(2));
    }

    @Test
    void statsStartAtZero() throws Exception {
        String code = codeOf(shorten(TARGET));

        mvc.perform(get("/api/shorturl/" + code + "/stats").with(freshClient()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.response.count").value(0));
    }

    // --- Not-found behaviour -------------------------------------------------

    @Test
    void redirectForUnknownIdIsARealHtml404() throws Exception {
        String unknownCode = urlShortUtil.encode(987_654_321L);

        mvc.perform(get("/r/" + unknownCode).with(freshClient()))
                .andExpect(status().isNotFound())
                .andExpect(view().name("not-found"));
    }

    @Test
    void redirectForMalformedCodeIsARealHtml404() throws Exception {
        mvc.perform(get("/r/!!!").with(freshClient()))
                .andExpect(status().isNotFound())
                .andExpect(view().name("not-found"));
    }

    @Test
    void notFoundPageRenders() throws Exception {
        mvc.perform(get("/not-found"))
                .andExpect(status().isOk())
                .andExpect(view().name("not-found"));
    }

    @Test
    void statsForUnknownIdReturnsJson404() throws Exception {
        String unknownCode = urlShortUtil.encode(987_654_321L);

        mvc.perform(get("/api/shorturl/" + unknownCode + "/stats").with(freshClient()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void statsForMalformedCodeReturnsJson404() throws Exception {
        mvc.perform(get("/api/shorturl/!!!/stats").with(freshClient()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void flywayAppliedTheBaselineMigration() {
        Integer applied = jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE success AND version IN ('1','2','3')", Integer.class);
        assertThat(applied).isEqualTo(3);
    }

    // --- Target URL validation ----------------------------------------------

    private void assertRejected(String url, String expectedMessage) throws Exception {
        mvc.perform(post("/api/shorturl").with(freshClient())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"" + url + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.message").value(expectedMessage));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM short_url", Long.class)).isZero();
    }

    @Test
    void createRejectsNonHttpSchemes() throws Exception {
        assertRejected("ftp://example.com/file", TargetUrlPolicy.SCHEME);
        assertRejected("file:///etc/passwd", TargetUrlPolicy.SCHEME);
    }

    @Test
    void createRejectsLoopbackAndPrivateAddresses() throws Exception {
        assertRejected("http://127.0.0.1/admin", TargetUrlPolicy.LOCAL_HOST);
        assertRejected("http://2130706433/", TargetUrlPolicy.LOCAL_HOST);
        assertRejected("http://169.254.169.254/latest/meta-data/", TargetUrlPolicy.LOCAL_HOST);
        assertRejected("http://192.168.0.1/", TargetUrlPolicy.LOCAL_HOST);
    }

    @Test
    void createRejectsLinksBackToThisService() throws Exception {
        // short-server.base-url is http://localhost:8080/ in these tests
        assertRejected("http://localhost:8080/r/abc", TargetUrlPolicy.OWN_HOST);
    }
}
