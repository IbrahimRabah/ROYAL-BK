package com.velora.api.gallery;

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
import com.velora.api.testsupport.TestImages;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.context.WebApplicationContext;

/** The «معرضنا» page: only videos that are on and have their file are public, in the admin's order. */
@SpringBootTest
class GalleryVideoIntegrationTest {

    private static final String ADMIN_URL = "/api/v1/admin/gallery/videos";
    private static final String PUBLIC_URL = "/api/v1/gallery/videos";

    /** The first bytes of an MP4 file: a box size, "ftyp", the brand "isom". */
    private static final byte[] MP4 = {0, 0, 0, 0x18, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm', 0, 0, 2, 0};

    @Autowired private WebApplicationContext context;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private StorageService storage;

    private MockMvc mvc;
    private final String tag = "GV" + UUID.randomUUID().toString().substring(0, 8);
    private final List<Long> ids = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    @AfterEach
    void cleanUp() {
        for (Long id : ids) {
            jdbc.queryForList("SELECT image_key FROM gallery_video WHERE id = ? AND image_key IS NOT NULL", String.class, id)
                    .forEach(storage::delete);
            jdbc.update("DELETE FROM audit_log WHERE entity_type = 'GALLERY_VIDEO' AND entity_id = ?", String.valueOf(id));
            jdbc.queryForList("SELECT video_key FROM gallery_video WHERE id = ? AND video_key IS NOT NULL", String.class, id)
                    .forEach(storage::delete);
            jdbc.queryForList("SELECT poster_key FROM gallery_video WHERE id = ? AND poster_key IS NOT NULL", String.class, id)
                    .forEach(storage::delete);
            jdbc.update("DELETE FROM gallery_video WHERE id = ?", id);
        }
        jdbc.update("DELETE FROM audit_log WHERE entity_type = 'GALLERY_VIDEO' AND entity_label LIKE ?", "%" + tag + "%");
    }

    @Test
    @DisplayName("A video shows once its file is uploaded and it is on; the order is the admin's; English falls back")
    void publicVideos() throws Exception {
        long first = create("فيديو الصالة");
        long second = create("فيديو الورشة");

        assertThat(mine(json(PUBLIC_URL))).as("no files yet: nothing public").isEmpty();

        uploadVideo(first, "tour.mp4", MP4).andExpect(status().isOk())
                .andExpect(jsonPath("$.showing").value(true))
                .andExpect(jsonPath("$.videoUrl").value(org.hamcrest.Matchers.endsWith(".mp4")));
        uploadVideo(second, "x.webm", new byte[] {0x1A, 0x45, (byte) 0xDF, (byte) 0xA3, 0, 0, 0, 0, 0, 0, 0, 0})
                .andExpect(status().isOk());
        mvc.perform(multipart(ADMIN_URL + "/" + second + "/poster")
                        .file(new MockMultipartFile("file", "p.png", "image/png", TestImages.png())).with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.posterUrl").isNotEmpty());

        List<JsonNode> shown = mine(json(PUBLIC_URL));
        assertThat(shown).extracting(n -> n.get("id").asLong()).containsExactly(first, second);
        assertThat(shown.get(1).get("posterUrl").asText()).isNotBlank();

        // Reorder, switch the first off.
        mvc.perform(put(ADMIN_URL + "/reorder").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"ids\":[" + second + "," + first + "]}")).andExpect(status().isOk());
        mvc.perform(post(ADMIN_URL + "/" + first + "/off").with(admin())).andExpect(status().isOk());
        assertThat(mine(json(PUBLIC_URL))).extracting(n -> n.get("id").asLong()).containsExactly(second);

        // English: the Arabic title is used when no English one was written.
        JsonNode en = mapper.readTree(mvc.perform(get(PUBLIC_URL).header("Accept-Language", "en"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(mine(en).get(0).get("title").asText()).contains("فيديو الورشة");
    }

    @Test
    @DisplayName("A file that is not a video is refused, whatever its name; deleting removes the files")
    void refusedAndDeleted() throws Exception {
        long id = create("فيديو");
        uploadVideo(id, "evil.mp4", TestImages.html()).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_FILE_TYPE"));
        uploadVideo(id, "tour.mp4", MP4).andExpect(status().isOk());
        String key = jdbc.queryForObject("SELECT video_key FROM gallery_video WHERE id = ?", String.class, id);
        assertThat(key).startsWith("gallery-videos/");
        assertThat(storage.exists(key)).isTrue();

        mvc.perform(delete(ADMIN_URL + "/" + id).with(admin())).andExpect(status().isNoContent());
        assertThat(storage.exists(key)).as("the file goes with the entry").isFalse();
        mvc.perform(delete(ADMIN_URL + "/" + id).with(admin())).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("A photo with no title shows; a photo and a video replace each other, files included")
    void photos() throws Exception {
        long id = createBody("{}");
        uploadPhoto(id).andExpect(status().isOk()).andExpect(jsonPath("$.showing").value(true))
                .andExpect(jsonPath("$.imageUrl").isNotEmpty());
        String photo = jdbc.queryForObject("SELECT image_key FROM gallery_video WHERE id = ?", String.class, id);
        JsonNode shown = mine(json(PUBLIC_URL)).get(0);
        assertThat(shown.hasNonNull("title")).isFalse();
        assertThat(shown.hasNonNull("imageUrl")).isTrue();
        assertThat(shown.hasNonNull("videoUrl")).isFalse();
        mvc.perform(multipart(ADMIN_URL + "/" + id + "/poster")
                        .file(new MockMultipartFile("file", "p.png", "image/png", TestImages.png())).with(admin()))
                .andExpect(status().isBadRequest());

        uploadVideo(id, "tour.mp4", MP4).andExpect(status().isOk());
        assertThat(storage.exists(photo)).as("the video took the photo's place").isFalse();
        String video = jdbc.queryForObject("SELECT video_key FROM gallery_video WHERE id = ?", String.class, id);
        uploadPhoto(id).andExpect(status().isOk());
        assertThat(storage.exists(video)).as("the photo took the video's place").isFalse();
        assertThat(mine(json(PUBLIC_URL)).get(0).hasNonNull("videoUrl")).isFalse();
    }

    @Test
    @DisplayName("An entry leads to its shop or portfolio category while that category is on")
    void category() throws Exception {
        for (String scope : List.of("PRODUCT", "PORTFOLIO")) {
            Long categoryId = jdbc.queryForObject("INSERT INTO category (slug, display_order, is_active, scope, created_at) "
                    + "OUTPUT INSERTED.id VALUES (?, 0, 1, ?, SYSDATETIMEOFFSET())", Long.class,
                    (tag + scope).toLowerCase(), scope);
            try {
                long id = createBody("{\"categoryId\":" + categoryId + "}");
                uploadPhoto(id).andExpect(status().isOk()).andExpect(jsonPath("$.categoryId").value(categoryId));
                JsonNode c = one(id).path("category");
                assertThat(c.path("id").asLong()).isEqualTo(categoryId);
                assertThat(c.path("scope").asText()).isEqualTo(scope);
                assertThat(c.path("slug").asText()).isEqualTo((tag + scope).toLowerCase());

                jdbc.update("UPDATE category SET is_active = 0 WHERE id = ?", categoryId);
                assertThat(one(id).hasNonNull("category")).as("no link to a closed category").isFalse();
            } finally {
                jdbc.update("DELETE FROM category WHERE id = ?", categoryId);
            }
        }
        mvc.perform(post(ADMIN_URL).with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"categoryId\":999999999}")).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("Only an admin manages the videos; the public list needs no login")
    void adminOnly() throws Exception {
        mvc.perform(get(ADMIN_URL)).andExpect(status().isUnauthorized());
        mvc.perform(get(ADMIN_URL).with(customer())).andExpect(status().isForbidden());
        mvc.perform(get(PUBLIC_URL)).andExpect(status().isOk());
    }

    private long create(String title) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("titleAr", title + " " + tag);
        m.put("descriptionAr", "وصف");
        String res = mvc.perform(post(ADMIN_URL).with(admin()).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(m)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long id = mapper.readTree(res).get("id").asLong();
        ids.add(id);
        return id;
    }

    private long createBody(String body) throws Exception {
        String res = mvc.perform(post(ADMIN_URL).with(admin()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long id = mapper.readTree(res).get("id").asLong();
        ids.add(id);
        return id;
    }

    private JsonNode one(long id) throws Exception {
        return mine(json(PUBLIC_URL)).stream().filter(n -> n.get("id").asLong() == id).findFirst().orElseThrow();
    }

    private ResultActions uploadPhoto(long id) throws Exception {
        return mvc.perform(multipart(ADMIN_URL + "/" + id + "/image")
                .file(new MockMultipartFile("file", "p.png", "image/png", TestImages.png())).with(admin()));
    }

    private ResultActions uploadVideo(long id, String name, byte[] bytes)
            throws Exception {
        return mvc.perform(multipart(ADMIN_URL + "/" + id + "/video")
                .file(new MockMultipartFile("file", name, "video/mp4", bytes)).with(admin()));
    }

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
        UserPrincipal p = UserPrincipal.of(999_072L, "gallery@example.com", null, List.of("ADMIN"));
        return authentication(new UsernamePasswordAuthenticationToken(p, null, p.authorities()));
    }

    private RequestPostProcessor customer() {
        UserPrincipal p = UserPrincipal.of(999_072L, "gallery@example.com", null, List.of("CUSTOMER"));
        return authentication(new UsernamePasswordAuthenticationToken(p, null, p.authorities()));
    }
}
