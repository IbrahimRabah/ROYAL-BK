package com.velora.api.marketing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.velora.api.common.storage.StorageService;
import com.velora.api.identity.security.UserPrincipal;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** The home page slider: only slides that are on, in their dates and with a picture are public, in order. */
@SpringBootTest
class HeroSlideIntegrationTest {

    private static final String ADMIN_URL = "/api/v1/admin/hero-slides";
    private static final String PUBLIC_URL = "/api/v1/hero-slides/active";

    @Autowired private WebApplicationContext context;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private StorageService storage;

    private MockMvc mvc;
    private final long staff = 999_071L;
    private final String tag = "HS" + UUID.randomUUID().toString().substring(0, 8);
    private final List<Long> ids = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    @AfterEach
    void cleanUp() {
        for (Long id : ids) {
            jdbc.queryForList("SELECT image_key FROM hero_slide WHERE id = ? AND image_key IS NOT NULL", String.class, id)
                    .forEach(storage::delete);
            jdbc.queryForList("SELECT image_mobile_key FROM hero_slide WHERE id = ? AND image_mobile_key IS NOT NULL",
                    String.class, id).forEach(storage::delete);
            jdbc.update("DELETE FROM hero_slide WHERE id = ?", id);
        }
        jdbc.update("DELETE FROM audit_log WHERE entity_type = 'HERO_SLIDE' AND entity_label LIKE ?", "%" + tag + "%");
    }

    @Test
    @DisplayName("A slide shows only once it has a picture, is on and is inside its dates; the order is the admin's")
    void publicSlides() throws Exception {
        long first = create("أولى", null, null, "/products");
        long second = create("ثانية", null, null, null);
        long later = create("لاحقة", now().plusDays(1), null, null);
        long ended = create("منتهية", now().minusDays(2), now().minusDays(1), null);

        // No pictures yet: nothing is public.
        assertThat(mine(json(PUBLIC_URL))).isEmpty();

        for (long id : List.of(first, second, later, ended)) {
            upload(id, "DESKTOP");
        }
        List<JsonNode> shown = mine(json(PUBLIC_URL));
        assertThat(shown).extracting(n -> n.get("id").asLong()).containsExactly(first, second);
        assertThat(shown.get(0).get("linkUrl").asText()).isEqualTo("/products");
        // Without a phone picture, the wide one is used for phones too.
        assertThat(shown.get(0).get("imageMobileUrl").asText()).isEqualTo(shown.get(0).get("imageUrl").asText());

        // Reordered, then one switched off.
        mvc.perform(put(ADMIN_URL + "/reorder").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("ids", List.of(second, first, later, ended)))))
                .andExpect(status().isOk());
        assertThat(mine(json(PUBLIC_URL))).extracting(n -> n.get("id").asLong()).containsExactly(second, first);
        mvc.perform(post(ADMIN_URL + "/" + second + "/off").with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.showingNow").value(false));
        assertThat(mine(json(PUBLIC_URL))).extracting(n -> n.get("id").asLong()).containsExactly(first);

        // A phone picture of its own.
        mvc.perform(multipart(ADMIN_URL + "/" + first + "/image").file(new MockMultipartFile("file", "m.png", "image/png", png()))
                        .param("kind", "MOBILE").with(admin()))
                .andExpect(status().isOk());
        JsonNode one = mine(json(PUBLIC_URL)).get(0);
        assertThat(one.get("imageMobileUrl").asText()).isNotEqualTo(one.get("imageUrl").asText());

        // Removing the wide picture hides it; deleting removes it.
        mvc.perform(delete(ADMIN_URL + "/" + first + "/image").param("kind", "DESKTOP").with(admin()))
                .andExpect(status().isOk());
        assertThat(mine(json(PUBLIC_URL))).isEmpty();
        mvc.perform(delete(ADMIN_URL + "/" + first).with(admin())).andExpect(status().isNoContent());
        mvc.perform(post(ADMIN_URL + "/" + first + "/on").with(admin())).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("Unsafe links, missing text and reversed dates are refused; only staff can manage slides")
    void validationAndAccess() throws Exception {
        mvc.perform(post(ADMIN_URL).with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content(body("رابط", null, null, "javascript:alert(1)"))).andExpect(status().isBadRequest());
        mvc.perform(post(ADMIN_URL).with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content(body("رابط", null, null, "//evil.example"))).andExpect(status().isBadRequest());
        mvc.perform(post(ADMIN_URL).with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content(body(" ", null, null, null))).andExpect(status().isBadRequest());
        mvc.perform(post(ADMIN_URL).with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content(body("تواريخ", now().plusDays(2), now().plusDays(1), null))).andExpect(status().isBadRequest());

        long id = create("صورة", null, null, "https://royal-iron.com/products");
        mvc.perform(multipart(ADMIN_URL + "/" + id + "/image")
                        .file(new MockMultipartFile("file", "x.png", "image/png", "not an image".getBytes()))
                        .with(admin()))
                .andExpect(status().is4xxClientError());

        mvc.perform(get(ADMIN_URL).with(customer())).andExpect(status().isForbidden());
        mvc.perform(get(ADMIN_URL)).andExpect(status().isUnauthorized());
        mvc.perform(get(PUBLIC_URL)).andExpect(status().isOk());
    }

    // ----------------------------------------------------------------- helpers

    private long create(String title, OffsetDateTime from, OffsetDateTime to, String link) throws Exception {
        String res = mvc.perform(post(ADMIN_URL).with(admin()).contentType(MediaType.APPLICATION_JSON)
                        .content(body(title, from, to, link)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long id = mapper.readTree(res).get("id").asLong();
        ids.add(id);
        return id;
    }

    private String body(String title, OffsetDateTime from, OffsetDateTime to, String link) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("titleAr", title.isBlank() ? title : title + " " + tag);
        m.put("titleEn", "Slide " + tag);
        m.put("linkUrl", link);
        m.put("startsAt", from == null ? null : from.toString());
        m.put("endsAt", to == null ? null : to.toString());
        return mapper.writeValueAsString(m);
    }

    private void upload(long id, String kind) throws Exception {
        mvc.perform(multipart(ADMIN_URL + "/" + id + "/image").file(new MockMultipartFile("file", "s.png", "image/png", png()))
                        .param("kind", kind).with(admin()))
                .andExpect(status().isOk());
    }

    /** The public slides made by this test (other slides may exist in the test database). */
    private List<JsonNode> mine(JsonNode list) {
        List<JsonNode> out = new ArrayList<>();
        list.forEach(n -> {
            if (ids.contains(n.get("id").asLong())) {
                out.add(n);
            }
        });
        return out;
    }

    private JsonNode json(String url) throws Exception {
        return mapper.readTree(mvc.perform(get(url)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
    }

    private RequestPostProcessor admin() {
        UserPrincipal p = UserPrincipal.of(staff, "hero@example.com", null, List.of("ADMIN"));
        return authentication(new UsernamePasswordAuthenticationToken(p, null, p.authorities()));
    }

    private RequestPostProcessor customer() {
        UserPrincipal p = UserPrincipal.of(staff, "hero@example.com", null, List.of("CUSTOMER"));
        return authentication(new UsernamePasswordAuthenticationToken(p, null, p.authorities()));
    }

    private static OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }

    private static byte[] png() throws Exception {
        BufferedImage image = new BufferedImage(30, 10, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
