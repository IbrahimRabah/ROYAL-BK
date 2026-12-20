package com.velora.api.catalog.importer;

import static com.velora.api.catalog.importer.ImportWorkbooks.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.velora.api.catalog.domain.Category;
import com.velora.api.catalog.domain.CategoryTranslation;
import com.velora.api.catalog.importer.dto.BulkUpdateResponse;
import com.velora.api.catalog.importer.dto.BulkUpdateResponse.Change;
import com.velora.api.catalog.importer.dto.BulkUpdateResponse.Row;
import com.velora.api.catalog.importer.dto.ImportMessage;
import com.velora.api.catalog.importer.service.BulkUpdateService;
import com.velora.api.catalog.importer.service.ImportTemplate;
import com.velora.api.catalog.importer.service.ProductImportService;
import com.velora.api.catalog.repository.CategoryRepository;
import com.velora.api.common.exception.BusinessException;
import com.velora.api.common.exception.ErrorCode;
import com.velora.api.identity.domain.AppUser;
import com.velora.api.identity.repository.AppUserRepository;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Updating products from the import template: only the filled cells change. The two products are made by the
 * real import, so an update starts from exactly what a real upload leaves behind.
 */
@SpringBootTest
class BulkUpdateIntegrationTest {

    @Autowired private BulkUpdateService service;
    @Autowired private ProductImportService importService;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private AppUserRepository userRepository;
    @Autowired private JdbcTemplate jdbc;

    private String tag;
    private String a;
    private String b;
    private Long actor;
    private Long categoryId;
    private Long otherCategoryId;
    private Long batchId;

    @BeforeEach
    void seed() {
        tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        a = "BUP" + tag + "A";
        b = "BUP" + tag + "B";

        AppUser user = new AppUser();
        user.setEmail("bulk-update-" + tag.toLowerCase() + "@example.com");
        user.setPasswordHash("not-a-real-hash");
        user.setFirstName("Bulk");
        actor = userRepository.save(user).getId();
        categoryId = category("one", "كراسي تحديث " + tag);
        otherCategoryId = category("two", "ترابيزات تحديث " + tag);

        batchId = importService.preview("seed.xlsx", ImportWorkbooks.empty(wb -> {
            ImportWorkbooks.put(wb, 1, row("sku", a, "category", "كراسي تحديث " + tag,
                    "name_ar", "كرسي بار أبيض", "name_en", "White Stool", "short_ar", "وصف قصير",
                    "desc_ar", "وصف كامل", "desc_en", "Full text", "meta_title_ar", "ميتا",
                    "slug", "bulk-a-" + tag.toLowerCase(), "price", "1000", "compare_at", "1200", "stock", "7",
                    "shipping_size", "صغير", "spec_width_cm", "50", "spec_material", "حديد"));
            ImportWorkbooks.put(wb, 2, row("sku", b, "category", "كراسي تحديث " + tag,
                    "name_ar", "كرسي بار أسود", "desc_ar", "وصف", "slug", "bulk-b-" + tag.toLowerCase(),
                    "price", "800", "stock", "5", "shipping_size", "صغير"));
        }), actor).id();
        importService.commit(batchId, actor);
    }

    private Long category(String key, String name) {
        Category category = new Category();
        category.setSlug("bulk-update-" + key + "-" + tag.toLowerCase());
        category.setActive(true);
        CategoryTranslation ar = new CategoryTranslation();
        ar.attachTo(category, "ar");
        ar.setName(name);
        category.getTranslations().put("ar", ar);
        return categoryRepository.save(category).getId();
    }

    @AfterEach
    void cleanUp() {
        String like = "BUP" + tag + "%";
        List<Long> products = jdbc.queryForList(
                "SELECT DISTINCT product_id FROM product_variant WHERE sku LIKE ?", Long.class, like);
        jdbc.update("DELETE FROM audit_log WHERE actor_id = ?", actor);
        for (String table : List.of("stock_movement", "inventory")) {
            jdbc.update("DELETE FROM " + table
                    + " WHERE variant_id IN (SELECT id FROM product_variant WHERE sku LIKE ?)", like);
        }
        jdbc.update("DELETE FROM product_variant WHERE sku LIKE ?", like);
        for (Long id : products) {
            jdbc.update("DELETE FROM product_attribute_value WHERE product_id = ?", id);
            jdbc.update("DELETE FROM product_translation WHERE product_id = ?", id);
            jdbc.update("DELETE FROM product WHERE id = ?", id);
        }
        jdbc.update("DELETE FROM import_batch WHERE id = ?", batchId);
        jdbc.update("DELETE FROM category_translation WHERE category_id IN (?, ?)", categoryId, otherCategoryId);
        jdbc.update("DELETE FROM category WHERE id IN (?, ?)", categoryId, otherCategoryId);
        jdbc.update("DELETE FROM app_user WHERE id = ?", actor);
    }

    // ------------------------------------------------------------------- one cell

    @Test
    @DisplayName("A row with only a price changes only the price; every other value stays")
    void onlyThePrice() {
        Map<String, Object> before = product(a);
        List<Map<String, Object>> textsBefore = texts(a);
        List<Map<String, Object>> specsBefore = specs(a);
        byte[] file = file(wb -> ImportWorkbooks.put(wb, 1, row("sku", a, "price_ag", "900")));

        BulkUpdateResponse preview = service.preview(file);
        assertThat(preview.applied()).isFalse();
        assertThat(preview.rows()).hasSize(1);
        assertThat(preview.rows().get(0).status()).isEqualTo("CHANGE");
        assertThat(preview.rows().get(0).changes())
                .containsExactly(new Change("price", "السعر بعد الخصم", "AG2", "1000.00", "900.00"));
        assertThat(product(a)).isEqualTo(before); // nothing saved

        assertThat(service.apply(file, actor).changed()).isEqualTo(1);

        Map<String, Object> after = product(a);
        assertThat(after.get("price").toString()).isEqualTo("900.0000");
        after.put("price", before.get("price"));
        assertThat(after).isEqualTo(before);
        assertThat(texts(a)).isEqualTo(textsBefore);
        assertThat(specs(a)).isEqualTo(specsBefore);
        assertThat(audits("PRICE_CHANGED")).isEqualTo(1);
        assertThat(audits("PRODUCT_BULK_UPDATED")).isZero();
    }

    @Test
    @DisplayName("The before-discount price alone can change, and 0 removes it")
    void compareAtAlone() {
        service.apply(file(wb -> ImportWorkbooks.put(wb, 1, row("sku", a, "compare_at", "1500"))), actor);
        assertThat(product(a).get("compare_at_price").toString()).isEqualTo("1500.0000");
        assertThat(product(a).get("price").toString()).isEqualTo("1000.0000");

        service.apply(file(wb -> ImportWorkbooks.put(wb, 1, row("sku", a, "compare_at", "0"))), actor);
        assertThat(product(a).get("compare_at_price")).isNull();

        Row low = only(file(wb -> ImportWorkbooks.put(wb, 1, row("sku", a, "compare_at", "700"))));
        assertThat(codes(low)).containsExactly("COMPARE_AT_BELOW_PRICE");
    }

    @Test
    @DisplayName("A new price that reaches the before-discount price removes it, and says so")
    void priceReachesCompareAt() {
        byte[] file = file(wb -> ImportWorkbooks.put(wb, 1, row("sku", a, "price", "1300")));
        Row row = only(file);
        assertThat(row.status()).isEqualTo("CHANGE_WARNING");
        assertThat(codes(row)).containsExactly("COMPARE_AT_REMOVED");
        service.apply(file, actor);
        assertThat(product(a).get("compare_at_price")).isNull();
    }

    // ------------------------------------------------------------------ whole row

    @Test
    @DisplayName("A full row replaces every value, keeps what the template cannot hold, and moves stock with a movement")
    void wholeRow() {
        jdbc.update("UPDATE product SET is_featured = 1 WHERE id = ?", product(a).get("product_id"));
        byte[] file = file(wb -> ImportWorkbooks.put(wb, 1, row("sku", a.toLowerCase(),
                "category", "ترابيزات تحديث " + tag, "name_ar", "ترابيزة زان", "name_en", "Beech Table",
                "short_ar", "قصير جديد", "desc_ar", "كامل جديد", "desc_en", "New text",
                "meta_title_ar", "ميتا جديد", "meta_title_en", "New meta", "meta_desc_ar", "وصف ميتا",
                "slug", "bulk-new-" + tag.toLowerCase(), "price", "2000", "compare_at", "2500", "stock", "12",
                "shipping_size", "كبير", "spec_width_cm", "180", "spec_swivel", "لا")));

        Row row = only(file);
        assertThat(codes(row)).containsExactly("SLUG_CHANGED");
        assertThat(row.changes()).extracting(Change::field).containsExactlyInAnyOrder("category", "name_ar",
                "name_en", "short_ar", "desc_ar", "desc_en", "meta_title_ar", "meta_title_en", "meta_desc_ar",
                "slug", "price", "compare_at", "stock", "shipping_size", "spec_width_cm", "spec_swivel");
        service.apply(file, actor);

        Map<String, Object> after = product(a);
        assertThat(after.get("category_id")).isEqualTo(otherCategoryId);
        assertThat(after.get("slug")).isEqualTo("bulk-new-" + tag.toLowerCase());
        assertThat(after.get("shipping_size_class")).isEqualTo("LARGE");
        assertThat(after.get("is_featured")).isEqualTo(true);
        assertThat(after.get("qty_on_hand")).isEqualTo(12);
        assertThat(texts(a)).extracting(t -> t.get("name")).containsExactly("ترابيزة زان", "Beech Table");
        assertThat(texts(a).get(0).get("search_text").toString()).contains("زان");
        assertThat(specs(a)).extracting(s -> s.get("code") + "=" + s.get("value_text"))
                .containsExactly("MATERIAL=حديد", "SWIVEL=لا", "WIDTH_CM=180"); // the untouched one is still there
        assertThat(jdbc.queryForList("SELECT m.quantity_delta FROM stock_movement m JOIN product_variant v "
                + "ON v.id = m.variant_id WHERE v.sku = ? AND m.movement_type = 'MANUAL_ADJUSTMENT'",
                Integer.class, a)).containsExactly(5);
        assertThat(audits("PRODUCT_BULK_UPDATED")).isEqualTo(1);

        // The same file again: every cell matches, so there is nothing to do.
        assertThat(only(file).status()).isEqualTo("UNCHANGED");
        assertThatThrownBy(() -> service.apply(file, actor)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.BULK_UPDATE_NOTHING_TO_APPLY));
    }

    @Test
    @DisplayName("A SKU that is only in the SEO sheet is updated from there")
    void seoSheetAlone() {
        byte[] file = file(wb -> {
            var seo = wb.getSheet(ImportTemplate.SHEET_SEO).createRow(4);
            seo.createCell(0).setCellValue(b);
            seo.createCell(ImportTemplate.column("meta_title_ar").index()).setCellValue("عنوان من السيو");
        });
        Row row = only(file);
        assertThat(row.rowNo()).isNull();
        assertThat(row.changes()).containsExactly(
                new Change("meta_title_ar", "Meta Title (عربي)", "SEO!P5", null, "عنوان من السيو"));
        service.apply(file, actor);
        assertThat(texts(b).get(0).get("meta_title")).isEqualTo("عنوان من السيو");
        assertThat(texts(b).get(0).get("name")).isEqualTo("كرسي بار أسود");
    }

    // --------------------------------------------------------------------- errors

    @Test
    @DisplayName("Rows with an error are skipped and the good ones are applied")
    void errorsAreSkipped() {
        byte[] file = file(wb -> {
            ImportWorkbooks.put(wb, 1, row("sku", "BUP" + tag + "NONE", "price", "10"));
            ImportWorkbooks.put(wb, 2, row("sku", a, "price", "950", "price_ag", "900"));
            ImportWorkbooks.put(wb, 3, row("sku", b, "stock", "9"));
            ImportWorkbooks.put(wb, 4, row("price", "10"));
        });
        BulkUpdateResponse preview = service.preview(file);
        assertThat(preview.rows()).extracting(r -> r.status() + codes(r)).containsExactly(
                "ERROR[SKU_NOT_FOUND]", "ERROR[PRICE_COLUMNS_DIFFER]", "CHANGE[]", "ERROR[REQUIRED]");

        service.apply(file, actor);
        assertThat(product(a).get("price").toString()).isEqualTo("1000.0000");
        assertThat(product(b).get("qty_on_hand")).isEqualTo(9);
    }

    @Test
    @DisplayName("Bad values, a repeated SKU, a taken slug, a missing English name and reserved stock are refused")
    void refused() {
        assertThat(codes(only(file(wb -> ImportWorkbooks.put(wb, 1, row("sku", a, "price", "abc"))))))
                .containsExactly("INVALID_NUMBER");
        assertThat(codes(only(file(wb -> ImportWorkbooks.put(wb, 1, row("sku", a, "price", "0"))))))
                .containsExactly("PRICE_ZERO");
        assertThat(codes(only(file(wb -> ImportWorkbooks.put(wb, 1, row("sku", a, "category", "قسم وهمي " + tag))))))
                .containsExactly("UNKNOWN_CATEGORY");
        assertThat(codes(only(file(wb -> ImportWorkbooks.put(wb, 1,
                row("sku", a, "slug", "bulk-b-" + tag.toLowerCase())))))).containsExactly("SLUG_TAKEN");
        assertThat(codes(only(file(wb -> ImportWorkbooks.put(wb, 1, row("sku", b, "desc_en", "Text"))))))
                .containsExactly("ENGLISH_NAME_REQUIRED");

        BulkUpdateResponse twice = service.preview(file(wb -> {
            ImportWorkbooks.put(wb, 1, row("sku", a, "price", "10"));
            ImportWorkbooks.put(wb, 2, row("sku", a, "price", "20"));
        }));
        assertThat(twice.errors()).isEqualTo(2);

        jdbc.update("UPDATE inventory SET qty_reserved = 3 WHERE variant_id = ?", product(a).get("variant_id"));
        assertThat(codes(only(file(wb -> ImportWorkbooks.put(wb, 1, row("sku", a, "stock", "2"))))))
                .containsExactly("STOCK_BELOW_RESERVED");
    }

    @Test
    @DisplayName("A bad specification cell is skipped with a warning, and the rest of its row is applied")
    void badSpecIsAWarning() {
        byte[] file = file(wb -> ImportWorkbooks.put(wb, 1, row("sku", a, "price", "990", "spec_width_cm", "عريض")));
        Row row = only(file);
        assertThat(row.status()).isEqualTo("CHANGE_WARNING");
        assertThat(codes(row)).containsExactly("INVALID_NUMBER");
        service.apply(file, actor);
        assertThat(specs(a)).extracting(s -> s.get("value_text")).contains("50");
    }

    // ---------------------------------------------------------------------- sheet

    @Test
    @DisplayName("The empty template and a bare SKU update nothing; a name in «اسم المنتج» is pointed out")
    void nothingFilled() throws Exception {
        assertThatThrownBy(() -> service.preview(ImportWorkbooks.template())).isInstanceOfSatisfying(
                BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.IMPORT_EMPTY));
        byte[] bareSku = file(wb -> ImportWorkbooks.put(wb, 1, row("sku", a)));
        assertThatThrownBy(() -> service.preview(bareSku)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.BULK_UPDATE_NOTHING_TO_APPLY));

        Row renamed = only(file(wb -> {
            ImportWorkbooks.put(wb, 1, row("sku", a));
            wb.getSheet(ImportTemplate.SHEET_MAIN).getRow(1).createCell(1).setCellValue("اسم مختلف تماما");
        }));
        assertThat(renamed.status()).isEqualTo("UNCHANGED");
        assertThat(codes(renamed)).containsExactly("NAME_COLUMN_NOT_READ");
    }

    @Test
    @DisplayName("Any other file is refused")
    void otherFiles() {
        byte[] altered = file(wb -> wb.getSheet(ImportTemplate.SHEET_MAIN).getRow(0).getCell(4).setCellValue("x"));
        assertThatThrownBy(() -> service.preview(altered)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.IMPORT_TEMPLATE_MISMATCH));
        assertThatThrownBy(() -> service.preview("not excel".getBytes())).isInstanceOf(BusinessException.class);
    }

    // -------------------------------------------------------------------- helpers

    private static byte[] file(Consumer<XSSFWorkbook> change) {
        return ImportWorkbooks.empty(change);
    }

    private Row only(byte[] file) {
        List<Row> rows = service.preview(file).rows();
        assertThat(rows).hasSize(1);
        return rows.get(0);
    }

    private static List<String> codes(Row row) {
        return row.messages().stream().map(ImportMessage::code).toList();
    }

    private Map<String, Object> product(String sku) {
        return jdbc.queryForMap("SELECT v.id AS variant_id, v.price, v.compare_at_price, v.tax_rate, v.weight_grams, "
                + "v.barcode, v.cost_price, p.id AS product_id, p.category_id, p.slug, p.status, p.fulfillment_type, "
                + "p.shipping_size_class, p.is_featured, i.qty_on_hand FROM product_variant v "
                + "JOIN product p ON p.id = v.product_id JOIN inventory i ON i.variant_id = v.id WHERE v.sku = ?", sku);
    }

    private List<Map<String, Object>> texts(String sku) {
        return jdbc.queryForList("SELECT t.* FROM product_translation t JOIN product_variant v "
                + "ON v.product_id = t.product_id WHERE v.sku = ? ORDER BY t.locale", sku);
    }

    private List<Map<String, Object>> specs(String sku) {
        return jdbc.queryForList("SELECT a.code, s.value_text FROM product_attribute_value s "
                + "JOIN attribute a ON a.id = s.attribute_id JOIN product_variant v ON v.product_id = s.product_id "
                + "WHERE v.sku = ? ORDER BY a.code", sku);
    }

    private int audits(String action) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE actor_id = ? AND action = ?",
                Integer.class, actor, action);
    }
}
