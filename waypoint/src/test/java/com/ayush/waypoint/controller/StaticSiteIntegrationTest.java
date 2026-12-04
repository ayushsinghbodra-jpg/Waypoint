package com.ayush.waypoint.controller;

import com.ayush.waypoint.support.AbstractWebTest;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** The website itself: that it is served, and that it can run under the strict Content-Security-Policy. */
class StaticSiteIntegrationTest extends AbstractWebTest {

    @Test
    void theRootForwardsToTheSingleAppShell() throws Exception {
        // MockMvc does not follow forwards (a real server does, and answers 200 text/html: checked with curl)
        mvc.perform(get("/").with(freshClient())).andExpect(status().isOk()).andExpect(forwardedUrl("index.html"));

        MvcResult result = mvc.perform(get("/index.html").with(freshClient())).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/html")).andReturn();
        String html = result.getResponse().getContentAsString();

        assertThat(html).contains("id=\"app\"").contains("type=\"module\" src=\"/js/main.js\"")
                .contains("/css/app.css").contains("/js/theme-init.js");
    }

    @Test
    void scriptsAndStylesAreServedWithTheRightTypes() throws Exception {
        for (String script : new String[]{"/js/main.js", "/js/api.js", "/js/ui.js", "/js/pages/dashboard.js", "/js/components/shortenForm.js", "/js/ornaments.js"}) {
            mvc.perform(get(script).with(freshClient())).andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith("text/javascript"));
        }
        mvc.perform(get("/css/app.css").with(freshClient())).andExpect(status().isOk()).andExpect(content().contentTypeCompatibleWith("text/css"));
        mvc.perform(get("/images/waypoint-logo.svg").with(freshClient())).andExpect(status().isOk());
    }

    @Test
    void thePagesCarryTheStrictContentSecurityPolicy() throws Exception {
        for (String path : new String[]{"/", "/js/main.js", "/css/app.css", "/not-found"}) {
            assertThat(mvc.perform(get(path).with(freshClient())).andReturn().getResponse().getHeader("Content-Security-Policy"))
                    .as(path).contains("script-src 'self'").contains("style-src 'self'").doesNotContain("unsafe-inline").doesNotContain("unsafe-eval");
        }
    }

    @Test
    void noPageUsesInlineStylesOrScriptsBecauseThePolicyWouldBlockThem() throws Exception {
        String home = mvc.perform(get("/").with(freshClient())).andReturn().getResponse().getContentAsString();
        String notFound = mvc.perform(get("/r/no-such-link-here").with(freshClient())).andReturn().getResponse().getContentAsString();
        createLink(null, "{\"url\":\"https://example.com/once\",\"alias\":\"once-only\",\"oneTime\":true}");
        mvc.perform(get("/r/once-only").with(freshClient()));
        String gone = mvc.perform(get("/r/once-only").with(freshClient())).andReturn().getResponse().getContentAsString();

        for (String html : new String[]{home, notFound, gone}) {
            assertThat(html).doesNotContainPattern("\\sstyle=").doesNotContainPattern("<style").doesNotContainPattern("\\son[a-z]+=\"")
                    .doesNotContainPattern("<script(?![^>]*\\ssrc=)");
        }
    }

    @Test
    void theErrorPagesUseTheSharedStylesAndTheirStatusCodes() throws Exception {
        mvc.perform(get("/r/no-such-link-here").with(freshClient())).andExpect(status().isNotFound())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("/css/app.css")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Short URL not found")));

        createLink(null, "{\"url\":\"https://example.com/once\",\"alias\":\"gone-soon\",\"oneTime\":true}");
        mvc.perform(get("/r/gone-soon").with(freshClient()));
        mvc.perform(get("/r/gone-soon").with(freshClient())).andExpect(status().isGone())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("no longer available")));
    }

    @Test
    void everyIconNameUsedByThePagesIsDefined() throws Exception {
        // a missing icon renders as an empty box, which no other test would notice
        String icons = mvc.perform(get("/js/icons.js").with(freshClient())).andReturn().getResponse().getContentAsString();
        java.util.Set<String> defined = new java.util.HashSet<>();
        java.util.regex.Matcher d = java.util.regex.Pattern.compile("^\\s{2}([a-zA-Z]+): '", java.util.regex.Pattern.MULTILINE).matcher(icons);
        while (d.find()) defined.add(d.group(1));

        java.util.Set<String> used = new java.util.TreeSet<>();
        for (String file : new String[]{"/js/main.js", "/js/ui.js", "/js/pages/home.js", "/js/pages/dashboard.js", "/js/pages/account.js",
                "/js/pages/features.js", "/js/pages/apiDocs.js", "/js/pages/status.js", "/js/pages/auth.js",
                "/js/components/shortenForm.js", "/js/components/linkViews.js", "/js/ornaments.js"}) {
            String js = mvc.perform(get(file).with(freshClient())).andReturn().getResponse().getContentAsString();
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("icon\\('([a-zA-Z-]+)'").matcher(js);
            while (m.find()) used.add(m.group(1));
            if (file.endsWith("/home.js") || file.endsWith("/features.js")) {                 // the only files with [iconName, title, text] tables
                m = java.util.regex.Pattern.compile("\\['([a-zA-Z-]+)', '[A-Z]").matcher(js);
                while (m.find()) used.add(m.group(1));
            }
        }
        used.removeAll(defined);
        assertThat(used).as("icons used but not defined").isEmpty();
    }
}
