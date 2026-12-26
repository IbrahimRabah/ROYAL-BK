package com.velora.api.catalog.label;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.velora.api.catalog.domain.FulfillmentType;
import com.velora.api.catalog.dto.admin.ProductCreateRequest;
import com.velora.api.catalog.dto.admin.ProductUpdateRequest;
import com.velora.api.catalog.dto.admin.TranslationRequest;
import com.velora.api.catalog.service.admin.ProductAdminService;
import com.velora.api.identity.security.UserPrincipal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Labels staff make: products are put under them, and the storefront filters by them and shows them as badges. */
@SpringBootTest
class ProductLabelIntegrationTest {

    private static final String ADMIN_URL = "/api/v1/admin/product-labels";
    private static final String PUBLIC_URL = "/api/v1/product-labels";
    private static final long ACTOR = 999_081L;

    @Autowired private WebApplicationContext context;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private ProductAdminService productService;

    private final List<Long> productIds = new ArrayList<>();
    private final List<Long> labelIds = new ArrayList<>();
    private MockMvc mvc;
    private Long categoryId;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
        String slug = "lbl-" + UUID.randomUUID().toString().substring(0, 12);
        jdbc.update("INSERT INTO category (slug, display_order, is_active, scope) "
                + "VALUES (?, 0, 1, 'PRODUCT')", slug);
        categoryId = jdbc.queryForObject("SELECT id FROM category WHERE slug = ?", Long.class, slug);
    }

    @AfterEach
    void cleanUp() {
        labelIds.forEach(id -> jdbc.update("DELETE FROM product_label WHERE id = ?", id));
        productIds.forEach(id -> {
            jdbc.update("DELETE FROM product_translation WHERE product_id = ?", id);
            jdbc.update("DELETE FROM product WHERE id = ?", id);
        });
        jdbc.update("DELETE FROM category WHERE id = ?", categoryId);
        jdbc.update("DELETE FROM audit_log WHERE entity_type = 'PRODUCT_LABEL' AND actor_id = ?", ACTOR);
    }

    @Test
    @DisplayName("Products under a label are found by it and wear its badge, in the language asked for")
    void labelReachesTheStorefront() throws Exception {
        long label = label("عروض الصيف", "Summer picks", true, true);
        long in = product(true);
        long draft = product(false);
        product(true);
        add(label, in, draft);
        add(label, in);

        JsonNode ar = json(get("/api/v1/products").param("labelId", "" + label).header("Accept-Language", "ar"));
        assertThat(ar.path("totalElements").asInt()).as("the draft and the unlabelled one stay out").isEqualTo(1);
        assertThat(ar.path("content").get(0).path("id").asLong()).isEqualTo(in);
        assertThat(ar.path("content").get(0).path("labels").get(0).path("name").asText()).isEqualTo("عروض الصيف");
        assertThat(ar.path("content").get(0).path("labels").get(0).path("theme").asText()).isEqualTo("RED");

        String slug = jdbc.queryForObject("SELECT slug FROM product WHERE id = ?", String.class, in);
        JsonNode detail = json(get("/api/v1/products/" + slug).header("Accept-Language", "en"));
        assertThat(detail.path("labels").get(0).path("name").asText()).isEqualTo("Summer picks");

        assertThat(row(label).path("productCount").asInt()).as("staff also count the draft").isEqualTo(2);
        assertThat(json(get(ADMIN_URL + "/" + label + "/products").with(admin())).path("totalElements").asInt()).isEqualTo(2);

        mvc.perform(delete(ADMIN_URL + "/" + label + "/products/" + in).with(admin())).andExpect(status().isOk())
                .andExpect(jsonPath("$.productCount").value(1));
        assertThat(json(get("/api/v1/products").param("labelId", "" + label)).path("totalElements").asInt()).isZero();
    }

    @Test
    @DisplayName("Switched off, a label shows nowhere; without the badge option it is only a strip")
    void switchedOff() throws Exception {
        long label = label("اختيارنا", null, true, false);
        long p = product(true);
        add(label, p);
        assertThat(publicIds()).contains(label);
        JsonNode card = json(get("/api/v1/products").param("labelId", "" + label)).path("content").get(0);
        assertThat(card.path("labels")).isEmpty();

        mvc.perform(post(ADMIN_URL + "/" + label + "/off").with(admin())).andExpect(status().isOk());
        assertThat(publicIds()).doesNotContain(label);
        assertThat(json(get("/api/v1/products").param("labelId", "" + label)).path("totalElements").asInt()).isZero();
        mvc.perform(post(ADMIN_URL + "/" + label + "/on").with(admin())).andExpect(status().isOk());
        assertThat(publicIds()).contains(label);
    }

    @Test
    @DisplayName("Deleting a label leaves its products")
    void deleting() throws Exception {
        long label = label("مؤقت", null, true, true);
        long p = product(true);
        add(label, p);
        mvc.perform(delete(ADMIN_URL + "/" + label).with(admin())).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM product WHERE id = ?", Integer.class, p)).isEqualTo(1);
        assertThat(productService.get(p).labelIds()).isEmpty();
    }

    @Test
    @DisplayName("The product form sets the whole set of labels; a request without them changes nothing")
    void fromTheProductForm() throws Exception {
        long a = label("أ", null, true, true);
        long b = label("ب", null, true, true);
        long p = product(true);
        update(p, List.of(a, b));
        assertThat(productService.get(p).labelIds()).containsExactly(a, b);
        update(p, null);
        assertThat(productService.get(p).labelIds()).containsExactly(a, b);
        update(p, List.of(b));
        assertThat(productService.get(p).labelIds()).containsExactly(b);
        update(p, List.of());
        assertThat(productService.get(p).labelIds()).isEmpty();
    }

    @Test
    @DisplayName("Labels come in the order staff gave them")
    void ordering() throws Exception {
        long a = label("أول", null, true, true);
        long b = label("ثاني", null, true, true);
        mvc.perform(put(ADMIN_URL + "/reorder").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"ids\":[" + b + "," + a + "]}")).andExpect(status().isOk());
        List<Long> ids = publicIds();
        assertThat(ids.indexOf(b)).isLessThan(ids.indexOf(a));
    }

    @Test
    @DisplayName("Only an admin manages labels; a name is required; an unknown product or label is refused")
    void refusals() throws Exception {
        mvc.perform(get(ADMIN_URL)).andExpect(status().isUnauthorized());
        mvc.perform(get(ADMIN_URL).with(as("CUSTOMER"))).andExpect(status().isForbidden());
        mvc.perform(get(PUBLIC_URL)).andExpect(status().isOk());
        mvc.perform(post(ADMIN_URL).with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"nameAr\":\" \",\"theme\":\"RED\"}")).andExpect(status().isBadRequest());
        long label = label("اختبار", null, true, true);
        mvc.perform(post(ADMIN_URL + "/" + label + "/products").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"ids\":[999999999]}")).andExpect(status().isNotFound());
        mvc.perform(post(ADMIN_URL + "/999999999/off").with(admin())).andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------- helpers

    private long label(String ar, String en, boolean home, boolean badge) throws Exception {
        String body = mapper.writeValueAsString(new java.util.HashMap<>() {{
            put("nameAr", ar);
            put("nameEn", en);
            put("theme", "RED");
            put("showOnHome", home);
            put("showAsBadge", badge);
        }});
        String response = mvc.perform(post(ADMIN_URL).with(admin()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long id = mapper.readTree(response).path("id").asLong();
        labelIds.add(id);
        return id;
    }

    private void add(long label, long... products) throws Exception {
        mvc.perform(post(ADMIN_URL + "/" + label + "/products").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"ids\":" + java.util.Arrays.toString(products) + "}")).andExpect(status().isOk());
    }

    private long product(boolean publish) {
        long id = productService.create(new ProductCreateRequest(categoryId, null, null, translations(),
                false, false, null, FulfillmentType.MADE_TO_ORDER, null)).id();
        productIds.add(id);
        if (publish) {
            productService.publish(id);
        }
        return id;
    }

    private void update(long id, List<Long> labels) {
        productService.update(id, new ProductUpdateRequest(categoryId, null, null, translations(), false, false,
                null, null, null, null, null, labels));
    }

    private static List<TranslationRequest> translations() {
        return List.of(new TranslationRequest("ar", "منتج ليبل " + UUID.randomUUID(), null, null, null, null));
    }

    private JsonNode row(long label) throws Exception {
        for (JsonNode n : json(get(ADMIN_URL).with(admin()))) {
            if (n.path("id").asLong() == label) {
                return n;
            }
        }
        throw new AssertionError("label missing");
    }

    private List<Long> publicIds() throws Exception {
        List<Long> ids = new ArrayList<>();
        json(get(PUBLIC_URL)).forEach(n -> ids.add(n.path("id").asLong()));
        return ids;
    }

    private JsonNode json(MockHttpServletRequestBuilder request) throws Exception {
        return mapper.readTree(mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
    }

    private RequestPostProcessor admin() {
        return as("ADMIN");
    }

    private RequestPostProcessor as(String role) {
        UserPrincipal p = UserPrincipal.of(ACTOR, "labels@example.com", null, List.of(role));
        return authentication(new UsernamePasswordAuthenticationToken(p, null, p.authorities()));
    }
}
