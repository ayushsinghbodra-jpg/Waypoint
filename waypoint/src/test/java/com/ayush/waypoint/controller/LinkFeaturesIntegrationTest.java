package com.ayush.waypoint.controller;

import com.ayush.waypoint.support.AbstractIntegrationTest;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.awt.image.BufferedImage;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class LinkFeaturesIntegrationTest extends AbstractIntegrationTest {

    private static final String TARGET = "https://example.com/feature";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private StringRedisTemplate redis;

    private ResultActions create(String json, String apiKey) throws Exception {
        var request = post("/api/shorturl").with(freshClient()).contentType(MediaType.APPLICATION_JSON).content(json);
        if (apiKey != null) {
            request.header("X-API-Key", apiKey);
        }
        return mvc.perform(request);
    }

    private String createOk(String json, String apiKey) throws Exception {
        String body = create(json, apiKey).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.response.code");
    }

    private String registerOwner(String name) throws Exception {
        String body = mvc.perform(post("/api/owners").with(freshClient()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.response.apiKey").value(org.hamcrest.Matchers.startsWith("wpk_")))
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.response.apiKey");
    }

    private ResultActions visit(String code) throws Exception {
        return mvc.perform(get("/r/" + code).with(freshClient()));
    }

    // --- aliases ------------------------------------------------------------

    @Test
    void aCustomAliasBecomesTheCodeAndRedirects() throws Exception {
        create("{\"url\":\"" + TARGET + "\",\"alias\":\"my-link\"}", null)
                .andExpect(jsonPath("$.response.code").value("my-link"))
                .andExpect(jsonPath("$.response.url").value("http://localhost:8080/r/my-link"));

        visit("my-link").andExpect(status().isTemporaryRedirect()).andExpect(header().string("Location", TARGET));
    }

    @Test
    void aTakenAliasIsA409() throws Exception {
        createOk("{\"url\":\"" + TARGET + "\",\"alias\":\"taken-one\"}", null);

        create("{\"url\":\"https://example.com/other\",\"alias\":\"taken-one\"}", null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.message").value("Alias is already taken"));
        visit("taken-one").andExpect(header().string("Location", TARGET)); // the first link is untouched
    }

    @Test
    void anAliasCannotCollideWithAnExistingGeneratedCode() throws Exception {
        String generated = createOk("{\"url\":\"" + TARGET + "\"}", null);

        create("{\"url\":\"https://example.com/other\",\"alias\":\"" + generated + "\"}", null)
                .andExpect(status().isConflict());
    }

    @Test
    void reservedAndMalformedAliasesAreA400() throws Exception {
        create("{\"url\":\"" + TARGET + "\",\"alias\":\"admin\"}", null)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.message").value("Alias is reserved"));
        create("{\"url\":\"" + TARGET + "\",\"alias\":\"ab\"}", null).andExpect(status().isBadRequest());
        create("{\"url\":\"" + TARGET + "\",\"alias\":\"has space\"}", null).andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM short_url", Long.class)).isZero();
    }

    // --- expiry and one-time --------------------------------------------------

    @Test
    void aLinkWorksUntilItExpiresAndTheCacheEntryNeverOutlivesIt() throws Exception {
        Instant expiresAt = Instant.now().plus(3, ChronoUnit.SECONDS);
        String code = createOk("{\"url\":\"" + TARGET + "\",\"expiresAt\":\"" + expiresAt + "\"}", null);

        visit(code).andExpect(status().isTemporaryRedirect()); // fills the cache
        Long ttlSeconds = redis.getExpire("link:" + code);
        assertThat(ttlSeconds).as("cache TTL is capped by the link's expiry").isBetween(1L, 3L);

        Thread.sleep(3_400);

        visit(code).andExpect(status().isGone()).andExpect(view().name("gone"));
    }

    @Test
    void anExpiryInThePastIsRejected() throws Exception {
        create("{\"url\":\"" + TARGET + "\",\"expiresAt\":\"2020-01-01T00:00:00Z\"}", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message").value("expiresAt must be in the future"));
    }

    @Test
    void aOneTimeLinkWorksOnceThenIsGoneAndIsNeverCached() throws Exception {
        String code = createOk("{\"url\":\"" + TARGET + "\",\"oneTime\":true}", null);

        visit(code).andExpect(status().isTemporaryRedirect()).andExpect(header().string("Location", TARGET));
        assertThat(redis.hasKey("link:" + code)).isFalse();
        visit(code).andExpect(status().isGone());
        visit(code).andExpect(status().isGone());

        mvc.perform(get("/api/shorturl/" + code + "/stats").with(freshClient()))
                .andExpect(jsonPath("$.response.oneTime").value(true))
                .andExpect(jsonPath("$.response.consumed").value(true));
    }

    // --- ownership and delete ---------------------------------------------------

    @Test
    void onlyTheOwnerCanDeleteAndDeletionEvictsTheCache() throws Exception {
        String ownerKey = registerOwner("Alice");
        String otherKey = registerOwner("Bob");
        String code = createOk("{\"url\":\"" + TARGET + "\"}", ownerKey);
        visit(code).andExpect(status().isTemporaryRedirect()); // now cached

        mvc.perform(delete("/api/shorturl/" + code).with(freshClient())).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/shorturl/" + code).with(freshClient()).header("X-API-Key", "wpk_not-a-real-key"))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/shorturl/" + code).with(freshClient()).header("X-API-Key", otherKey))
                .andExpect(status().isForbidden());
        visit(code).andExpect(status().isTemporaryRedirect()); // still there

        mvc.perform(delete("/api/shorturl/" + code).with(freshClient()).header("X-API-Key", ownerKey))
                .andExpect(status().isNoContent());

        visit(code).andExpect(status().isNotFound()); // cache entry evicted too
        mvc.perform(delete("/api/shorturl/" + code).with(freshClient()).header("X-API-Key", ownerKey))
                .andExpect(status().isNotFound());
    }

    @Test
    void anonymousLinksCannotBeDeleted() throws Exception {
        String key = registerOwner("Carol");
        String code = createOk("{\"url\":\"" + TARGET + "\"}", null);

        mvc.perform(delete("/api/shorturl/" + code).with(freshClient()).header("X-API-Key", key))
                .andExpect(status().isForbidden());
    }

    @Test
    void creatingWithAnInvalidKeyFailsInsteadOfSilentlyCreatingAnAnonymousLink() throws Exception {
        create("{\"url\":\"" + TARGET + "\"}", "wpk_bogus").andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM short_url", Long.class)).isZero();
    }

    @Test
    void theApiKeyIsStoredOnlyAsAHash() throws Exception {
        String key = registerOwner("Dave");

        String stored = jdbc.queryForObject("SELECT api_key_hash FROM owner", String.class);

        assertThat(stored).hasSize(64).doesNotContain(key);
    }

    @Test
    void registeringAnOwnerRequiresAName() throws Exception {
        mvc.perform(post("/api/owners").with(freshClient()).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"  \"}"))
                .andExpect(status().isBadRequest());
    }

    // --- QR codes -------------------------------------------------------------

    @Test
    void theQrCodeIsAPngThatDecodesToTheShortUrl() throws Exception {
        String code = createOk("{\"url\":\"" + TARGET + "\"}", null);

        byte[] png = mvc.perform(get("/api/shorturl/" + code + "/qr.png").with(freshClient()))
                .andExpect(status().isOk()).andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andReturn().getResponse().getContentAsByteArray();

        assertThat(png).startsWith(new byte[]{(byte) 0x89, 'P', 'N', 'G'});
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
        String decoded = new MultiFormatReader().decode(
                new BinaryBitmap(new HybridBinarizer(new BufferedImageLuminanceSource(image)))).getText();
        assertThat(decoded).isEqualTo("http://localhost:8080/r/" + code);
    }

    @Test
    void theQrSizeIsClamped() throws Exception {
        String code = createOk("{\"url\":\"" + TARGET + "\"}", null);

        for (int[] c : new int[][]{{100_000, 1024}, {1, 64}, {300, 300}}) {
            byte[] png = mvc.perform(get("/api/shorturl/" + code + "/qr.png?size=" + c[0]).with(freshClient()))
                    .andReturn().getResponse().getContentAsByteArray();
            assertThat(ImageIO.read(new ByteArrayInputStream(png)).getWidth()).as("size=%d", c[0]).isEqualTo(c[1]);
        }
    }

    @Test
    void theQrCodeForAnUnknownLinkIs404() throws Exception {
        mvc.perform(get("/api/shorturl/nothere/qr.png").with(freshClient())).andExpect(status().isNotFound());
    }

    // --- OpenAPI -------------------------------------------------------------

    @Test
    void theOpenApiSpecDescribesTheApi() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/shorturl']").exists())
                .andExpect(jsonPath("$.paths['/api/shorturl/{code}']").exists())
                .andExpect(jsonPath("$.paths['/api/shorturl/{code}/qr.png']").exists())
                .andExpect(jsonPath("$.paths['/api/owners']").exists());
    }

    @Test
    void swaggerUiIsServed() throws Exception {
        mvc.perform(get("/swagger-ui.html")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
    }
}
