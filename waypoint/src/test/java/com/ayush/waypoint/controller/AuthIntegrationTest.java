package com.ayush.waypoint.controller;

import com.ayush.waypoint.support.AbstractWebTest;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AuthIntegrationTest extends AbstractWebTest {

    private MvcResult login(String email, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").with(freshClient()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password))).andReturn();
    }

    @Test
    void registeringCreatesAnAccountAndLogsYouIn() throws Exception {
        MvcResult result = mvc.perform(post("/api/auth/register").with(freshClient()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Ada Lovelace\",\"email\":\"Ada@Example.com\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.response.name").value("Ada Lovelace"))
                .andExpect(jsonPath("$.response.email").value("ada@example.com"))
                .andExpect(jsonPath("$.response.hasApiKey").value(false))
                .andExpect(jsonPath("$.response.passwordHash").doesNotExist())
                .andReturn();

        String cookie = result.getResponse().getHeader("Set-Cookie");
        assertThat(cookie).startsWith("wp_session=").contains("HttpOnly").contains("SameSite=Lax").contains("Path=/")
                .doesNotContain("Secure");   // plain http in this test; Secure is added for https requests
        assertThat(cookie).contains("Max-Age=1209600");
    }

    @Test
    void theSessionCookieIsSecureWhenTheRequestIsHttps() throws Exception {
        MvcResult result = mvc.perform(post("/api/auth/register").with(freshClient()).secure(true)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Sec\",\"email\":\"sec@example.com\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isCreated()).andReturn();

        assertThat(result.getResponse().getHeader("Set-Cookie")).contains("Secure");
        assertThat(result.getResponse().getHeader("Strict-Transport-Security")).contains("max-age");
    }

    @Test
    void thePasswordAndTheSessionTokenAreNeverStoredInTheClear() throws Exception {
        String token = register("Grace", "grace@example.com");

        String passwordHash = jdbc.queryForObject("SELECT password_hash FROM owner WHERE email = 'grace@example.com'", String.class);
        String storedSession = jdbc.queryForObject("SELECT token_hash FROM owner_session", String.class);

        assertThat(passwordHash).startsWith("$2").doesNotContain(PASSWORD);
        assertThat(storedSession).hasSize(64).isNotEqualTo(token);
    }

    @Test
    void meReturnsTheUserForAValidSessionAnd401Otherwise() throws Exception {
        String token = register("Alan", "alan@example.com");

        mvc.perform(get("/api/auth/me").with(freshClient()).with(loggedIn(token)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.response.email").value("alan@example.com"));
        mvc.perform(get("/api/auth/me").with(freshClient())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").with(freshClient()).with(cookieOnly("not-a-real-token"))).andExpect(status().isUnauthorized());
    }

    @Test
    void anEmailCanOnlyBeRegisteredOnceWhateverItsCase() throws Exception {
        register("First", "same@example.com");

        mvc.perform(post("/api/auth/register").with(freshClient()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Second\",\"email\":\"SAME@example.com\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.message").value("An account with this email already exists"));
    }

    @Test
    void registrationRejectsBadInput() throws Exception {
        String[] bodies = {
                "{\"name\":\"X\",\"email\":\"x@example.com\",\"password\":\"short\"}",
                "{\"name\":\"X\",\"email\":\"not-an-email\",\"password\":\"" + PASSWORD + "\"}",
                "{\"name\":\"  \",\"email\":\"x@example.com\",\"password\":\"" + PASSWORD + "\"}",
                "{\"name\":\"X\",\"email\":\"x@example.com\",\"password\":\"" + "p".repeat(73) + "\"}",
                // 40 characters but 80 bytes: BCrypt would silently truncate, so it is refused
                "{\"name\":\"X\",\"email\":\"x@example.com\",\"password\":\"" + "é".repeat(40) + "\"}",
        };
        for (String body : bodies) {
            mvc.perform(post("/api/auth/register").with(freshClient()).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner", Long.class)).isZero();
    }

    @Test
    void loggingInWorksAndAWrongPasswordLooksTheSameAsAnUnknownEmail() throws Exception {
        register("Linus", "linus@example.com");

        MvcResult ok = login("LINUS@example.com", PASSWORD);
        MvcResult wrongPassword = login("linus@example.com", "wrong-password-123");
        MvcResult unknownEmail = login("nobody@example.com", PASSWORD);

        assertThat(ok.getResponse().getStatus()).isEqualTo(200);
        assertThat(ok.getResponse().getHeader("Set-Cookie")).startsWith("wp_session=");
        assertThat(wrongPassword.getResponse().getStatus()).isEqualTo(401);
        assertThat(unknownEmail.getResponse().getStatus()).isEqualTo(401);
        assertThat(JsonPath.<String>read(json(wrongPassword), "$.error.message"))
                .isEqualTo(JsonPath.<String>read(json(unknownEmail), "$.error.message"))
                .isEqualTo("Invalid email or password");
        assertThat(wrongPassword.getResponse().getHeader("Set-Cookie")).isNull();
    }

    @Test
    void accountsCreatedThroughTheApiOnlyHaveNoPasswordToLogInWith() throws Exception {
        mvc.perform(post("/api/owners").with(freshClient()).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"bot\"}"))
                .andExpect(status().isCreated());

        assertThat(login("bot@example.com", PASSWORD).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void loggingOutEndsTheSessionButNeedsTheCsrfHeader() throws Exception {
        String token = register("Out", "out@example.com");

        mvc.perform(post("/api/auth/logout").with(freshClient()).with(cookieOnly(token))).andExpect(status().isForbidden());
        mvc.perform(get("/api/auth/me").with(freshClient()).with(cookieOnly(token))).andExpect(status().isOk());

        MvcResult out = mvc.perform(post("/api/auth/logout").with(freshClient()).with(loggedIn(token)))
                .andExpect(status().isNoContent()).andReturn();
        assertThat(out.getResponse().getHeader("Set-Cookie")).contains("Max-Age=0");
        mvc.perform(get("/api/auth/me").with(freshClient()).with(cookieOnly(token))).andExpect(status().isUnauthorized());
    }

    @Test
    void loggingOutEverywhereEndsEverySession() throws Exception {
        String first = register("Multi", "multi@example.com");
        String second = tokenFrom(login("multi@example.com", PASSWORD));

        mvc.perform(post("/api/auth/logout-all").with(freshClient()).with(loggedIn(first))).andExpect(status().isNoContent());

        mvc.perform(get("/api/auth/me").with(freshClient()).with(cookieOnly(first))).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").with(freshClient()).with(cookieOnly(second))).andExpect(status().isUnauthorized());
    }

    @Test
    void anExpiredSessionIsRejected() throws Exception {
        String token = register("Old", "old@example.com");
        jdbc.update("UPDATE owner_session SET expires_at = now() - interval '1 minute'");

        mvc.perform(get("/api/auth/me").with(freshClient()).with(cookieOnly(token))).andExpect(status().isUnauthorized());
    }

    @Test
    void aCookieAuthenticatedWriteWithoutTheCsrfHeaderIsRefused() throws Exception {
        String token = register("Csrf", "csrf@example.com");

        mvc.perform(post("/api/shorturl").with(freshClient()).with(cookieOnly(token)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com/x\"}"))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM short_url", Long.class)).isZero();
    }

    @Test
    void linksCreatedWhileLoggedInBelongToTheAccount() throws Exception {
        String token = register("Owner", "owner@example.com");

        createLink(token, "{\"url\":\"https://example.com/mine\"}");
        createLink(null, "{\"url\":\"https://example.com/anonymous\"}");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM short_url WHERE owner_id IS NOT NULL", Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM short_url WHERE owner_id IS NULL", Long.class)).isEqualTo(1L);
    }

    @Test
    void generatingAnApiKeyShowsItOnceAndReplacesTheOldOne() throws Exception {
        String token = register("Dev", "dev@example.com");

        String first = JsonPath.read(json(mvc.perform(post("/api/auth/api-key").with(freshClient()).with(loggedIn(token)))
                .andExpect(status().isOk()).andReturn()), "$.response.apiKey");
        mvc.perform(get("/api/auth/me").with(freshClient()).with(loggedIn(token))).andExpect(jsonPath("$.response.hasApiKey").value(true));
        String second = JsonPath.read(json(mvc.perform(post("/api/auth/api-key").with(freshClient()).with(loggedIn(token)))
                .andReturn()), "$.response.apiKey");

        assertThat(first).startsWith("wpk_").isNotEqualTo(second);
        // the key works for the API...
        mvc.perform(post("/api/shorturl").with(freshClient()).header("X-API-Key", second).contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://example.com/by-key\"}")).andExpect(status().isCreated());
        // ...and the replaced one does not
        mvc.perform(post("/api/shorturl").with(freshClient()).header("X-API-Key", first).contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://example.com/old-key\"}")).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT api_key_hash FROM owner", String.class)).hasSize(64).isNotEqualTo(second);
    }

    @Test
    void loginAndRegistrationAreRateLimitedPerClientButOtherCallsAreNot() throws Exception {
        for (int i = 1; i <= 10; i++) {
            assertThat(attemptLoginFrom("198.51.100.50").getResponse().getStatus()).as("attempt %d", i).isEqualTo(401);
        }
        assertThat(attemptLoginFrom("198.51.100.50").getResponse().getStatus()).as("11th attempt").isEqualTo(429);
        assertThat(attemptLoginFrom("198.51.100.51").getResponse().getStatus()).as("another client").isEqualTo(401);
        // the same client can still use the rest of the API
        mvc.perform(get("/api/status").with(r -> { r.setRemoteAddr("198.51.100.50"); return r; })).andExpect(status().isOk());
    }

    private MvcResult attemptLoginFrom(String address) throws Exception {
        return mvc.perform(post("/api/auth/login").with(r -> { r.setRemoteAddr(address); return r; })
                .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"x@example.com\",\"password\":\"nope-nope-nope\"}")).andReturn();
    }
}
