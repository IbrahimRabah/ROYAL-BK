package com.velora.api.marketing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.velora.api.common.storage.StorageService;
import com.velora.api.identity.security.UserPrincipal;
import com.velora.api.testsupport.TestImages;
import java.nio.charset.StandardCharsets;
import java.util.List;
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

/** The furniture and architectural banners: staff replace any part, clearing it brings the built-in one back. */
@SpringBootTest
class DepartmentBannerIntegrationTest {

    private static final String ADMIN_URL = "/api/v1/admin/department-banners";
    private static final String PUBLIC_URL = "/api/v1/department-banners";

    @Autowired private WebApplicationContext context;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private StorageService storage;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
        reset();
    }

    @AfterEach
    void cleanUp() {
        reset();
        jdbc.update("DELETE FROM audit_log WHERE entity_type = 'DEPARTMENT_BANNER' AND actor_id = 999073");
    }

    @Test
    @DisplayName("Words come in the language asked for; an untranslated or blank one is absent, not the other language")
    void words() throws Exception {
        mvc.perform(put(ADMIN_URL + "/FURNITURE").with(admin()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"titleAr\":\" أثاث الشتاء \",\"titleEn\":\"Winter furniture\",\"subtitleAr\":\"عروض\","
                                + "\"buttonAr\":\"  \"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.titleAr").value("أثاث الشتاء"));

        JsonNode ar = banner("FURNITURE", "ar");
        assertThat(ar.path("title").asText()).isEqualTo("أثاث الشتاء");
        assertThat(ar.path("subtitle").asText()).isEqualTo("عروض");
        assertThat(ar.hasNonNull("button")).as("blank = built-in").isFalse();
        JsonNode en = banner("FURNITURE", "en");
        assertThat(en.path("title").asText()).isEqualTo("Winter furniture");
        assertThat(en.hasNonNull("subtitle")).isFalse();
        assertThat(banner("ARCHITECTURAL", "ar").hasNonNull("title")).as("the other banner is untouched").isFalse();
    }

    @Test
    @DisplayName("A picture replaces the one before it, and removing it deletes the file")
    void pictures() throws Exception {
        String first = upload("DESKTOP");
        String second = upload("DESKTOP");
        upload("MOBILE");
        assertThat(storage.exists(first)).as("the replaced file goes").isFalse();
        assertThat(storage.exists(second)).isTrue();
        assertThat(banner("ARCHITECTURAL", "ar").path("imageUrl").asText()).endsWith(second);
        assertThat(banner("ARCHITECTURAL", "ar").hasNonNull("imageMobileUrl")).isTrue();

        mvc.perform(delete(ADMIN_URL + "/ARCHITECTURAL/image").with(admin())).andExpect(status().isOk());
        assertThat(storage.exists(second)).isFalse();
        assertThat(banner("ARCHITECTURAL", "ar").hasNonNull("imageUrl")).isFalse();
        assertThat(banner("ARCHITECTURAL", "ar").hasNonNull("imageMobileUrl")).as("the phone picture stays").isTrue();
    }

    @Test
    @DisplayName("Only an admin changes the banners; reading needs no login; an unknown department is refused")
    void adminOnly() throws Exception {
        mvc.perform(get(ADMIN_URL)).andExpect(status().isUnauthorized());
        mvc.perform(get(ADMIN_URL).with(as("CUSTOMER"))).andExpect(status().isForbidden());
        mvc.perform(get(ADMIN_URL).with(admin())).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        mvc.perform(get(PUBLIC_URL)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        mvc.perform(put(ADMIN_URL + "/GARDEN").with(admin()).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    private String upload(String kind) throws Exception {
        mvc.perform(multipart(ADMIN_URL + "/ARCHITECTURAL/image").file(
                        new MockMultipartFile("file", "b.png", "image/png", TestImages.png()))
                .param("kind", kind).with(admin())).andExpect(status().isOk());
        return jdbc.queryForObject("SELECT " + ("MOBILE".equals(kind) ? "image_mobile_key" : "image_key")
                + " FROM department_banner WHERE department = 'ARCHITECTURAL'", String.class);
    }

    private JsonNode banner(String department, String locale) throws Exception {
        JsonNode list = mapper.readTree(mvc.perform(get(PUBLIC_URL).header("Accept-Language", locale))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        for (JsonNode n : list) {
            if (department.equals(n.path("department").asText())) {
                return n;
            }
        }
        throw new AssertionError(department + " missing");
    }

    private void reset() {
        for (String column : List.of("image_key", "image_mobile_key")) {
            jdbc.queryForList("SELECT " + column + " FROM department_banner WHERE " + column + " IS NOT NULL", String.class)
                    .forEach(storage::delete);
        }
        jdbc.update("UPDATE department_banner SET title_ar = NULL, title_en = NULL, subtitle_ar = NULL, "
                + "subtitle_en = NULL, button_ar = NULL, button_en = NULL, image_key = NULL, image_mobile_key = NULL");
    }

    private RequestPostProcessor admin() {
        return as("ADMIN");
    }

    private RequestPostProcessor as(String role) {
        UserPrincipal p = UserPrincipal.of(999_073L, "banners@example.com", null, List.of(role));
        return authentication(new UsernamePasswordAuthenticationToken(p, null, p.authorities()));
    }
}
