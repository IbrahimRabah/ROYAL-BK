package com.velora.api.catalog.feed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.velora.api.catalog.feed.service.MetaProductFeedService;
import com.velora.api.marketing.service.PromotionPricingService;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/** The file Meta reads: what is in it, under which id, and at which price. */
@SpringBootTest
class MetaProductFeedIntegrationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MetaProductFeedService feed;
    @Autowired private PromotionPricingService pricing;

    private final String tag = UUID.randomUUID().toString().substring(0, 8);
    private final List<Long> productIds = new ArrayList<>();
    private Long parentId;
    private Long childId;

    @BeforeEach
    void setUp() {
        parentId = category("feed-p-" + tag, null, "غرفة النوم");
        childId = category("feed-c-" + tag, parentId, "تسريحات & مرايات");
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM promotion WHERE name_ar = ?", tag);
        jdbc.update("DELETE FROM product_label WHERE name_ar LIKE ?", "%" + tag);
        pricing.invalidate();
        for (Long id : productIds) {
            jdbc.update("DELETE FROM inventory WHERE variant_id IN (SELECT id FROM product_variant WHERE product_id = ?)", id);
            jdbc.update("DELETE FROM product_image WHERE product_id = ?", id);
            jdbc.update("DELETE FROM product_variant WHERE product_id = ?", id);
            jdbc.update("DELETE FROM product_translation WHERE product_id = ?", id);
            jdbc.update("DELETE FROM product WHERE id = ?", id);
        }
        for (Long id : new Long[] {childId, parentId}) {
            jdbc.update("DELETE FROM category_translation WHERE category_id = ?", id);
            jdbc.update("DELETE FROM category WHERE id = ?", id);
        }
    }

    @Test
    @DisplayName("An item carries the SKU, the was and now prices, the section path, the page and the picture")
    void item() throws Exception {
        long p = product("a", "ACTIVE", true);
        variant(p, "A", "1000", "2000", 5);

        Element item = item("A");
        assertThat(text(item, "g:title")).isEqualTo("تسريحة <a>");
        assertThat(text(item, "g:description")).isEqualTo("وصف & تفاصيل");
        assertThat(text(item, "g:availability")).isEqualTo("in stock");
        assertThat(text(item, "g:condition")).isEqualTo("new");
        assertThat(text(item, "g:price")).isEqualTo("2000.00 EGP");
        assertThat(text(item, "g:sale_price")).isEqualTo("1000.00 EGP");
        assertThat(text(item, "g:product_type")).isEqualTo("غرفة النوم > تسريحات & مرايات");
        assertThat(text(item, "g:link")).endsWith("/products/feed-" + tag + "-a");
        assertThat(text(item, "g:image_link")).endsWith("feed/a.jpg");
        assertThat(text(item, "g:brand")).isEqualTo("Royal Iron");
        assertThat(text(item, "g:item_group_id")).as("a single variant is not a group").isNull();
    }

    @Test
    @DisplayName("Drafts, archived products and archived variants are absent; sold out stays, marked so")
    void whatIsIn() throws Exception {
        variant(product("draft", "DRAFT", true), "DRAFT", "10", null, 5);
        long archived = product("arch", "ACTIVE", true);
        variant(archived, "ARCH", "10", null, 5);
        jdbc.update("UPDATE product SET archived_at = SYSDATETIMEOFFSET() WHERE id = ?", archived);
        variant(product("nopic", "ACTIVE", false), "NOPIC", "10", null, 5);
        long p = product("sold", "ACTIVE", true);
        variant(p, "SOLD", "10", null, 0);
        variant(p, "GONE", "10", null, 5);
        jdbc.update("UPDATE product_variant SET archived_at = SYSDATETIMEOFFSET(), status = 'ARCHIVED' WHERE sku = ?",
                sku("GONE"));

        for (String absent : List.of("DRAFT", "ARCH", "NOPIC", "GONE")) {
            assertThat(item(absent)).as(absent).isNull();
        }
        assertThat(text(item("SOLD"), "g:availability")).isEqualTo("out of stock");
        assertThat(text(item("SOLD"), "g:sale_price")).as("no discount, no sale price").isNull();
    }

    @Test
    @DisplayName("Two variants are two items in one group")
    void variants() throws Exception {
        long p = product("two", "ACTIVE", true);
        variant(p, "V1", "100", null, 5);
        variant(p, "V2", "150", null, 5);
        assertThat(text(item("V1"), "g:item_group_id")).isEqualTo("P" + p);
        assertThat(text(item("V2"), "g:item_group_id")).isEqualTo("P" + p);
        assertThat(text(item("V2"), "g:price")).isEqualTo("150.00 EGP");
    }

    @Test
    @DisplayName("A running promotion is the sale price, as on the store")
    void promotion() throws Exception {
        long p = product("promo", "ACTIVE", true);
        variant(p, "PROMO", "1000", null, 5);
        jdbc.update("INSERT INTO promotion (name_ar, scope, target_id, discount_percent, status, starts_at, ends_at, "
                + "created_at, updated_at) VALUES (?, 'PRODUCT', ?, 25, 'ACTIVE', DATEADD(day, -1, SYSDATETIMEOFFSET()), "
                + "DATEADD(day, 1, SYSDATETIMEOFFSET()), SYSDATETIMEOFFSET(), SYSDATETIMEOFFSET())", tag, p);
        pricing.invalidate();
        assertThat(text(item("PROMO"), "g:price")).isEqualTo("1000.00 EGP");
        assertThat(text(item("PROMO"), "g:sale_price")).isEqualTo("750.00 EGP");
    }

    @Test
    @DisplayName("Active labels and the new-arrival mark go out as custom labels, to build product sets on")
    void customLabels() throws Exception {
        long marked = product("marked", "ACTIVE", true);
        variant(marked, "MARKED", "10", null, 5);
        variant(product("plain", "ACTIVE", true), "PLAIN", "10", null, 5);
        jdbc.update("UPDATE product SET is_new_arrival = 1 WHERE id = ?", marked);
        label(marked, "عروض", true, 2);
        label(marked, "الاكثر مبيعا", true, 1);
        label(marked, "متوقف", false, 0);

        assertThat(text(item("MARKED"), "g:custom_label_0")).isEqualTo("الاكثر مبيعا" + tag + " | عروض" + tag);
        assertThat(text(item("MARKED"), "g:custom_label_1")).isEqualTo("وصل حديثا");
        assertThat(text(item("PLAIN"), "g:custom_label_0")).isNull();
        assertThat(text(item("PLAIN"), "g:custom_label_1")).isNull();
    }

    @Test
    @DisplayName("Meta reads the file without signing in")
    void isPublic() throws Exception {
        MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build()
                .perform(get("/api/v1/feeds/meta-products.xml")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_XML));
    }

    // ------------------------------------------------------------------- helpers

    private Element item(String suffix) throws Exception {
        NodeList items = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new InputSource(new StringReader(feed.build()))).getElementsByTagName("item");
        for (int i = 0; i < items.getLength(); i++) {
            if (sku(suffix).equals(text((Element) items.item(i), "g:id"))) {
                return (Element) items.item(i);
            }
        }
        return null;
    }

    private static String text(Element item, String name) {
        NodeList found = item.getElementsByTagName(name);
        return found.getLength() == 0 ? null : found.item(0).getTextContent();
    }

    private String sku(String suffix) {
        return "FEED-" + tag + "-" + suffix;
    }

    private Long category(String slug, Long parent, String name) {
        jdbc.update("INSERT INTO category (parent_id, slug, display_order, is_active, scope) "
                + "VALUES (?, ?, 0, 1, 'PRODUCT')", parent, slug);
        Long id = jdbc.queryForObject("SELECT id FROM category WHERE slug = ?", Long.class, slug);
        jdbc.update("INSERT INTO category_translation (category_id, locale, name) VALUES (?, 'ar', ?)", id, name);
        return id;
    }

    private long product(String name, String status, boolean picture) {
        String slug = "feed-" + tag + "-" + name;
        jdbc.update("INSERT INTO product (category_id, slug, status, fulfillment_type) VALUES (?, ?, ?, 'READY_MADE')",
                childId, slug, status);
        Long id = jdbc.queryForObject("SELECT id FROM product WHERE slug = ?", Long.class, slug);
        productIds.add(id);
        jdbc.update("INSERT INTO product_translation (product_id, locale, name, description, search_text) "
                + "VALUES (?, 'ar', ?, ?, ?)", id, "تسريحة <" + name + ">", "وصف & تفاصيل" + (char) 2, name);
        if (picture) {
            jdbc.update("INSERT INTO product_image (product_id, url, is_main, display_order) VALUES (?, ?, 1, 0)",
                    id, "feed/" + name + ".jpg");
        }
        return id;
    }

    private void label(long product, String name, boolean active, int position) {
        jdbc.update("INSERT INTO product_label (name_ar, theme, is_active, position, created_at, updated_at) "
                + "VALUES (?, 'RED', ?, ?, SYSDATETIMEOFFSET(), SYSDATETIMEOFFSET())", name + tag, active, position);
        jdbc.update("INSERT INTO product_label_item (product_id, label_id) SELECT ?, id FROM product_label "
                + "WHERE name_ar = ?", product, name + tag);
    }

    private void variant(long product, String suffix, String price, String was, int stock) {
        jdbc.update("INSERT INTO product_variant (product_id, sku, price, compare_at_price, tax_rate, weight_grams, "
                + "status) VALUES (?, ?, CAST(? AS DECIMAL(19,4)), CAST(? AS DECIMAL(19,4)), 0, 100, 'ACTIVE')",
                product, sku(suffix), price, was);
        jdbc.update("INSERT INTO inventory (variant_id, qty_on_hand, qty_reserved) "
                + "SELECT id, ?, 0 FROM product_variant WHERE sku = ?", stock, sku(suffix));
    }
}
