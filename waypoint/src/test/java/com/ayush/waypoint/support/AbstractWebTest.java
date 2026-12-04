package com.ayush.waypoint.support;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Helpers for tests that act as logged-in website users. */
public abstract class AbstractWebTest extends AbstractIntegrationTest {

    protected static final String PASSWORD = "correct-horse-battery";

    @Autowired
    protected MockMvc mvc;

    /** Registers an account and returns its session token (the value of the wp_session cookie). */
    protected String register(String name, String email) throws Exception {
        MvcResult result = mvc.perform(post("/api/auth/register").with(freshClient())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"%s\",\"email\":\"%s\",\"password\":\"%s\"}".formatted(name, email, PASSWORD)))
                .andExpect(status().isCreated()).andReturn();
        return tokenFrom(result);
    }

    protected static String tokenFrom(MvcResult result) {
        String setCookie = result.getResponse().getHeader("Set-Cookie");
        if (setCookie == null || !setCookie.startsWith("wp_session=")) {
            throw new AssertionError("no session cookie in: " + setCookie);
        }
        return setCookie.substring("wp_session=".length(), setCookie.indexOf(';'));
    }

    /** Sends the session cookie, and the CSRF header the website always sends. */
    protected static RequestPostProcessor loggedIn(String token) {
        return request -> {
            request.setCookies(new Cookie("wp_session", token));
            request.addHeader("X-Requested-With", "waypoint");
            return request;
        };
    }

    /** Only the cookie, as a request from another website would carry it. */
    protected static RequestPostProcessor cookieOnly(String token) {
        return request -> {
            request.setCookies(new Cookie("wp_session", token));
            return request;
        };
    }

    protected String createLink(String token, String json) throws Exception {
        var request = post("/api/shorturl").with(freshClient()).contentType(MediaType.APPLICATION_JSON).content(json);
        if (token != null) {
            request.with(loggedIn(token));
        }
        String body = mvc.perform(request).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.response.code");
    }

    protected String json(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString();
    }

    protected MvcResult getAs(String token, String path) throws Exception {
        return mvc.perform(get(path).with(freshClient()).with(loggedIn(token))).andReturn();
    }
}
