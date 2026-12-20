package com.velora.api.catalog.importer.service;

import com.velora.api.audit.domain.AuditAction;
import com.velora.api.audit.service.AuditService;
import com.velora.api.catalog.domain.FulfillmentType;
import com.velora.api.catalog.domain.Product;
import com.velora.api.catalog.domain.ProductAttributeValue;
import com.velora.api.catalog.domain.ProductStatus;
import com.velora.api.catalog.domain.ProductTranslation;
import com.velora.api.catalog.domain.ProductVariant;
import com.velora.api.catalog.domain.ShippingSizeClass;
import com.velora.api.catalog.dto.admin.ProductCreateRequest.SpecificationRequest;
import com.velora.api.catalog.dto.admin.ProductUpdateRequest;
import com.velora.api.catalog.dto.admin.TranslationRequest;
import com.velora.api.catalog.dto.admin.VariantSaveRequest;
import com.velora.api.catalog.dto.admin.VariantSaveRequest.VariantItem;
import com.velora.api.catalog.importer.dto.BulkUpdateResponse;
import com.velora.api.catalog.importer.dto.BulkUpdateResponse.Change;
import com.velora.api.catalog.importer.dto.ImportMessage;
import com.velora.api.catalog.importer.dto.ImportRowData;
import com.velora.api.catalog.importer.service.ImportRowProcessor.Lookup;
import com.velora.api.catalog.importer.service.ImportRowProcessor.Parsed;
import com.velora.api.catalog.importer.service.ImportSheetReader.RawRow;
import com.velora.api.catalog.importer.service.ImportTemplate.Column;
import com.velora.api.catalog.repository.ProductRepository;
import com.velora.api.catalog.repository.ProductVariantRepository;
import com.velora.api.catalog.service.admin.ProductAdminService;
import com.velora.api.catalog.service.admin.VariantAdminService;
import com.velora.api.common.exception.BusinessException;
import com.velora.api.common.exception.ErrorCode;
import com.velora.api.common.util.ArabicNormalizer;
import com.velora.api.common.util.MoneyUtils;
import com.velora.api.inventory.domain.Inventory;
import com.velora.api.inventory.dto.StockAdjustRequest;
import com.velora.api.inventory.repository.InventoryRepository;
import com.velora.api.inventory.service.InventoryAdminService;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Updates existing products from the product import template. The SKU says which product; every filled cell
 * replaces that one value, and an empty cell means "leave it as it is". So a row may carry one new price or a
 * whole new set of data.
 *
 * <p>Preview says what each row would change and saves nothing. Apply runs the same checks again on the same
 * file and changes only the rows without an error, in one transaction. Cells are read and validated by the
 * import itself ({@link ImportRowProcessor#parse}), so the two uploads cannot disagree about what a cell means.
 *
 * <p>Writing goes through {@link ProductAdminService}, {@link VariantAdminService} and
 * {@link InventoryAdminService}: search text, the price audit and the stock movement stay in one place.
 *
 * <p>Two things an empty cell cannot express: a discount is removed by writing 0 (or the price itself) in the
 * before-discount column, and other values can be replaced but not blanked.
 */
@Service
public class BulkUpdateService {

    private static final Logger log = LoggerFactory.getLogger(BulkUpdateService.class);

    private static final String STOCK_REASON = "تحديث جماعي من ملف Excel";
    private static final int SKU_CHUNK = 1000;
    private static final int SHOWN_LENGTH = 300;
    private static final Pattern ZERO = Pattern.compile("0+(\\.0+)?");

    /** Findings of the import that only make sense for a NEW product, where an empty cell is a missing value. */
    private static final Set<String> CREATE_ONLY = Set.of("NO_DESCRIPTION", "SEO_ROW_MISSING", "ENGLISH_NAME_REQUIRED");

    private final ImportSheetReader reader;
    private final ImportRowProcessor processor;
    private final ProductRepository productRepository;
    private final ProductVariantRepository variantRepository;
    private final InventoryRepository inventoryRepository;
    private final ProductAdminService productService;
    private final VariantAdminService variantService;
    private final InventoryAdminService inventoryService;
    private final AuditService auditService;

    public BulkUpdateService(ImportSheetReader reader,
                             ImportRowProcessor processor,
                             ProductRepository productRepository,
                             ProductVariantRepository variantRepository,
                             InventoryRepository inventoryRepository,
                             ProductAdminService productService,
                             VariantAdminService variantService,
                             InventoryAdminService inventoryService,
                             AuditService auditService) {
        this.reader = reader;
        this.processor = processor;
        this.productRepository = productRepository;
        this.variantRepository = variantRepository;
        this.inventoryRepository = inventoryRepository;
        this.productService = productService;
        this.variantService = variantService;
        this.inventoryService = inventoryService;
        this.auditService = auditService;
    }

    // ------------------------------------------------------------- preview / apply

    /** What the file would change. Saves nothing. */
    @Transactional(readOnly = true)
    public BulkUpdateResponse preview(byte[] content) {
        return toResponse(evaluate(reader.readForUpdate(content), processor.loadLookup()), false);
    }

    /** Updates every row without an error, in one transaction. */
    @Transactional
    public BulkUpdateResponse apply(byte[] content, Long actorId) {
        Lookup lookup = processor.loadLookup();
        List<Plan> plans = evaluate(reader.readForUpdate(content), lookup);
        BulkUpdateResponse result = toResponse(plans, true);
        if (result.changed() == 0) {
            throw new BusinessException(ErrorCode.BULK_UPDATE_NOTHING_TO_APPLY);
        }
        for (Plan plan : plans) {
            if (plan.hasErrors() || plan.changes.isEmpty()) {
                continue;
            }
            try {
                write(plan, lookup, actorId);
            } catch (BusinessException e) {
                // The whole transaction rolls back; say which product stopped it.
                throw new BusinessException(e.getErrorCode(),
                        plan.sku + ": " + e.getMessage() + ". Nothing was saved");
            }
        }
        log.info("Bulk update: {} changed, {} unchanged, {} errors, by user {}",
                result.changed(), result.unchanged(), result.errors(), actorId);
        return result;
    }

    // -------------------------------------------------------------------- evaluate

    /** One row of the sheet: what it would change, and what is wrong with it. */
    private static final class Plan {
        private final RawRow raw;
        private final Map<String, String> sources;
        private final String sku;
        private ProductVariant variant;

        private final List<Change> changes = new ArrayList<>();
        private final List<ImportMessage> messages = new ArrayList<>();

        private Long categoryId;
        private String slug;
        private FulfillmentType fulfillment;
        private ShippingSizeClass size;
        private final Map<String, String> texts = new HashMap<>();
        private final Map<String, String> specs = new LinkedHashMap<>();
        private boolean productChanges;

        private boolean variantChanges;
        private BigDecimal price;
        private BigDecimal compareAt;
        private Integer stock;

        private Plan(RawRow raw, Map<String, String> sources) {
            this.raw = raw;
            this.sources = sources;
            this.sku = raw.get("sku").toUpperCase(Locale.ROOT);
        }

        private boolean hasErrors() {
            return messages.stream().anyMatch(ImportMessage::isError);
        }

        private void error(String field, String code, String message) {
            add(ImportMessage.error(field, code, message));
        }

        private void warning(String field, String code, String message) {
            add(ImportMessage.warning(field, code, message));
        }

        /** Points the finding at the cell the value was read from, which may be one of the repeated columns. */
        private void add(ImportMessage m) {
            Column source = source(m.field());
            messages.add(source == null ? m : new ImportMessage(source.header(), m.field(), cell(source),
                    m.severity(), m.code(), m.message()));
        }

        private void change(String field, String before, String after) {
            Column source = source(field);
            changes.add(new Change(field, source == null ? null : source.header(),
                    source == null ? null : cell(source), shorten(before), shorten(after)));
        }

        private Column source(String field) {
            return field == null ? null : ImportTemplate.column(sources.getOrDefault(field, field));
        }

        private String cell(Column c) {
            if (c.sheet() == ImportTemplate.Sheet.MAIN) {
                return raw.rowNo() == 0 ? null : ImportTemplate.columnLetter(c.index()) + raw.rowNo();
            }
            return raw.seoRowNo() == null ? null
                    : "SEO!" + ImportTemplate.columnLetter(c.index()) + raw.seoRowNo();
        }
    }

    private List<Plan> evaluate(List<RawRow> raws, Lookup lookup) {
        Map<String, ProductVariant> bySku = loadVariants(raws);
        Map<String, Long> skuCounts = raws.stream().map(r -> r.get("sku").toUpperCase(Locale.ROOT))
                .filter(s -> !s.isEmpty())
                .collect(Collectors.groupingBy(s -> s, Collectors.counting()));

        List<Plan> plans = new ArrayList<>();
        Map<String, String> productValues = new HashMap<>();
        for (RawRow raw : raws) {
            ProductVariant variant = bySku.get(raw.get("sku").toUpperCase(Locale.ROOT));
            boolean labelDiffers = labelDiffers(raw, variant);
            if (!ImportSheetReader.hasValues(raw) && !labelDiffers) {
                continue; // a SKU and nothing else: nothing to update
            }
            Plan plan = plan(raw, variant, skuCounts, lookup, productValues);
            if (labelDiffers && raw.get("name_ar").isEmpty() && raw.get("name_ar_seo").isEmpty()
                    && !plan.hasErrors()) {
                plan.warning("name_ar", "NAME_COLUMN_NOT_READ",
                        "The product name is changed from the column «" + ImportTemplate.column("name_ar").header()
                                + "», not from «اسم المنتج»");
            }
            plans.add(plan);
        }
        flagDuplicateSlugs(plans);
        if (plans.isEmpty()) {
            throw new BusinessException(ErrorCode.BULK_UPDATE_NOTHING_TO_APPLY);
        }
        return plans;
    }

    private Map<String, ProductVariant> loadVariants(List<RawRow> raws) {
        List<String> skus = raws.stream().map(r -> r.get("sku").toUpperCase(Locale.ROOT))
                .filter(s -> !s.isEmpty()).distinct().toList();
        Map<String, ProductVariant> bySku = new HashMap<>();
        for (int i = 0; i < skus.size(); i += SKU_CHUNK) {
            for (ProductVariant v : variantRepository.findBySkuInWithProduct(
                    skus.subList(i, Math.min(i + SKU_CHUNK, skus.size())))) {
                bySku.put(v.getSku().toUpperCase(Locale.ROOT), v);
            }
        }
        return bySku;
    }

    /** Someone typed a new name in «اسم المنتج», a column the template has but nothing reads. */
    private static boolean labelDiffers(RawRow raw, ProductVariant variant) {
        String label = ArabicNormalizer.normalize(raw.values().getOrDefault(ImportSheetReader.PRODUCT_LABEL, ""));
        if (label == null || label.isBlank() || variant == null) {
            return false;
        }
        String name = ArabicNormalizer.normalize(variant.getProduct().nameFor("ar"));
        return name == null || !name.contains(label);
    }

    private Plan plan(RawRow original, ProductVariant variant, Map<String, Long> skuCounts, Lookup lookup,
                      Map<String, String> productValues) {
        Map<String, String> values = new LinkedHashMap<>(original.values());
        Map<String, String> sources = ImportSheetReader.applyFallbacks(values);
        boolean removeCompareAt = ZERO.matcher(plainNumber(values.getOrDefault("compare_at", ""))).matches();
        if (removeCompareAt) {
            values.put("compare_at", "");
        }

        Plan plan = new Plan(original, sources);
        Parsed parsed = processor.parse(new RawRow(original.rowNo(), original.seoRowNo(), values));
        for (ImportMessage m : parsed.messages()) {
            boolean emptyCell = "REQUIRED".equals(m.code()) && !"sku".equals(m.field());
            if (!emptyCell && !CREATE_ONLY.contains(m.code())) {
                plan.add(m);
            }
        }

        if (plan.sku.isEmpty()) {
            return plan; // REQUIRED is already there
        }
        if (skuCounts.getOrDefault(plan.sku, 0L) > 1 || "1".equals(original.get(ImportSheetReader.SEO_DUPLICATE))) {
            plan.error("sku", "DUPLICATE_SKU", "This SKU appears more than once in the same sheet");
        }
        if (priceColumnsDiffer(original)) {
            plan.error("price", "PRICE_COLUMNS_DIFFER",
                    "The price is written in more than one column with different values. Make them equal, or fill one");
        }
        if (variant == null) {
            plan.error("sku", "SKU_NOT_FOUND", "No product on the site has this SKU");
            return plan;
        }
        plan.variant = variant;
        if (variant.getArchivedAt() != null || variant.getProduct().getStatus() == ProductStatus.ARCHIVED) {
            plan.error("sku", "SKU_IS_ARCHIVED", "This product is archived");
            return plan;
        }

        planProduct(plan, parsed.data(), lookup);
        planVariant(plan, parsed.data(), removeCompareAt);
        claimSharedValues(plan, parsed.data(), productValues);
        return plan;
    }

    private void planProduct(Plan plan, ImportRowData d, Lookup lookup) {
        Product p = plan.variant.getProduct();

        if (d.categoryName() != null) {
            List<ImportMessage> found = new ArrayList<>();
            Long categoryId = processor.matchCategory(d.categoryName(), lookup, found);
            found.forEach(plan::add);
            if (categoryId != null && !categoryId.equals(p.getCategory().getId())) {
                plan.categoryId = categoryId;
                plan.change("category", p.getCategory().nameFor("ar"), d.categoryName());
            }
        }

        ProductTranslation ar = p.getTranslations().get("ar");
        ProductTranslation en = p.getTranslations().get("en");
        text(plan, "name_ar", ar == null ? null : ar.getName(), d.nameAr());
        text(plan, "short_ar", ar == null ? null : ar.getShortDescription(), d.shortAr());
        text(plan, "desc_ar", ar == null ? null : ar.getDescription(), d.descAr());
        text(plan, "meta_title_ar", ar == null ? null : ar.getMetaTitle(), d.metaTitleAr());
        text(plan, "meta_desc_ar", ar == null ? null : ar.getMetaDescription(), d.metaDescAr());
        text(plan, "name_en", en == null ? null : en.getName(), d.nameEn());
        text(plan, "desc_en", en == null ? null : en.getDescription(), d.descEn());
        text(plan, "meta_title_en", en == null ? null : en.getMetaTitle(), d.metaTitleEn());
        text(plan, "meta_desc_en", en == null ? null : en.getMetaDescription(), d.metaDescEn());
        if (ar == null && d.nameAr() == null && plan.texts.keySet().stream().anyMatch(k -> k.endsWith("_ar"))) {
            plan.error("name_ar", "ARABIC_NAME_REQUIRED", "This product has no Arabic name yet: fill it too");
        }
        if (en == null && d.nameEn() == null && plan.texts.keySet().stream().anyMatch(k -> k.endsWith("_en"))) {
            plan.error("name_en", "ENGLISH_NAME_REQUIRED",
                    "An English name is required when any other English field is filled");
        }

        if (d.slug() != null && !d.slug().equals(p.getSlug())) {
            if (productRepository.existsBySlugAndIdNot(d.slug(), p.getId())) {
                plan.error("slug", "SLUG_TAKEN", "Another product already uses the slug " + d.slug());
            } else {
                plan.slug = d.slug();
                plan.change("slug", p.getSlug(), d.slug());
                plan.warning("slug", "SLUG_CHANGED", "The product's address changes: old links to it stop working");
            }
        }

        if (d.fulfillmentType() != null && d.fulfillmentType() != p.getFulfillmentType()) {
            plan.fulfillment = d.fulfillmentType();
            plan.change("fulfillment_type", p.getFulfillmentType().name(), d.fulfillmentType().name());
        }
        if (d.shippingSizeClass() != null && d.shippingSizeClass() != p.getShippingSizeClass()) {
            plan.size = d.shippingSizeClass();
            plan.change("shipping_size", p.getShippingSizeClass() == null ? null : p.getShippingSizeClass().name(),
                    d.shippingSizeClass().name());
        }

        d.specs().forEach((code, value) -> {
            String field = "spec_" + code.toLowerCase(Locale.ROOT);
            String problem = lookup.attributeProblem(code);
            if (problem != null) {
                plan.error(field, "ATTRIBUTE_SETUP", problem);
                return;
            }
            ProductAttributeValue current = p.getSpecifications().stream()
                    .filter(s -> code.equals(s.getAttribute().getCode())).findFirst().orElse(null);
            String before = current == null ? null : current.getValueText();
            if (!sameValue(before, value)) {
                plan.specs.put(code, value);
                plan.change(field, before, value);
            }
        });

        plan.productChanges = !plan.changes.isEmpty();
        FulfillmentType type = plan.fulfillment != null ? plan.fulfillment : p.getFulfillmentType();
        if (plan.productChanges && type == FulfillmentType.READY_MADE
                && plan.size == null && p.getShippingSizeClass() == null) {
            plan.error("shipping_size", "SIZE_REQUIRED", "A ready-to-ship product needs a shipping size");
        }
        if (plan.productChanges
                && p.getVariants().stream().filter(v -> v.getArchivedAt() == null).distinct().count() > 1) {
            plan.warning(null, "SHARED_PRODUCT",
                    "This product has other options (SKUs): everything but the price and the stock changes for them too");
        }
    }

    private void planVariant(Plan plan, ImportRowData d, boolean removeCompareAt) {
        ProductVariant v = plan.variant;
        BigDecimal newPrice = d.price() == null ? v.getPrice() : d.price();
        BigDecimal newCompareAt = v.getCompareAtPrice();

        if (d.compareAtPrice() != null) {
            int cmp = d.compareAtPrice().compareTo(newPrice);
            if (cmp < 0 && d.price() == null) { // with a price in the row, parse() has already said it
                plan.error("compare_at", "COMPARE_AT_BELOW_PRICE",
                        "The price before discount cannot be lower than the current price");
            }
            newCompareAt = cmp <= 0 ? null : d.compareAtPrice(); // equal is no discount
        } else if (removeCompareAt) {
            newCompareAt = null;
        } else if (newCompareAt != null && newPrice.compareTo(v.getPrice()) != 0
                && newCompareAt.compareTo(newPrice) <= 0) {
            // A "was" price at or below the price would show a discount that is not one.
            newCompareAt = null;
            plan.warning("price", "COMPARE_AT_REMOVED",
                    "The price before discount is removed, because the new price is not below it");
        }

        boolean priceMoves = newPrice.compareTo(v.getPrice()) != 0;
        boolean compareMoves = v.getCompareAtPrice() == null ? newCompareAt != null
                : newCompareAt == null || newCompareAt.compareTo(v.getCompareAtPrice()) != 0;
        if (priceMoves) {
            plan.change("price", money(v.getPrice()), money(newPrice));
        }
        if (compareMoves) {
            plan.change("compare_at", money(v.getCompareAtPrice()), money(newCompareAt));
        }
        plan.variantChanges = priceMoves || compareMoves;
        plan.price = newPrice;
        plan.compareAt = newCompareAt;

        if (d.stock() != null) {
            Inventory inventory = inventoryRepository.findByVariantId(v.getId()).orElse(null);
            if (inventory == null) {
                plan.error("stock", "INVENTORY_RECORD_MISSING", "This SKU has no inventory record");
            } else if (d.stock() < inventory.getQtyReserved()) {
                plan.error("stock", "STOCK_BELOW_RESERVED",
                        inventory.getQtyReserved() + " unit(s) are reserved for orders in progress");
            } else if (d.stock().intValue() != inventory.getQtyOnHand()) {
                plan.stock = d.stock();
                plan.change("stock", String.valueOf(inventory.getQtyOnHand()), String.valueOf(d.stock()));
            }
        }
    }

    private static void text(Plan plan, String key, String before, String after) {
        if (after != null && !sameText(before, after)) {
            plan.texts.put(key, after);
            plan.change(key, before, after);
        }
    }

    /** Two SKUs of one product share its name, category and specifications: they must not ask for two values. */
    private static void claimSharedValues(Plan plan, ImportRowData d, Map<String, String> claimed) {
        if (plan.hasErrors()) {
            return;
        }
        Map<String, String> wanted = new LinkedHashMap<>(ImportRowValues.of(d));
        List.of("sku", "price", "compare_at", "stock").forEach(wanted::remove);
        String prefix = plan.variant.getProduct().getId() + "|";
        for (Map.Entry<String, String> e : wanted.entrySet()) {
            if (e.getValue() == null || e.getValue().isEmpty()) {
                continue;
            }
            String other = claimed.putIfAbsent(prefix + e.getKey(), e.getValue());
            if (other != null && !sameValue(other, e.getValue())) {
                plan.error(e.getKey(), "SHARED_VALUE_CONFLICT",
                        "Another SKU of the same product asks for a different value in this column");
            }
        }
    }

    private static void flagDuplicateSlugs(List<Plan> plans) {
        Map<String, Set<Long>> products = new HashMap<>();
        for (Plan p : plans) {
            if (p.slug != null) {
                products.computeIfAbsent(p.slug, k -> new LinkedHashSet<>()).add(p.variant.getProduct().getId());
            }
        }
        for (Plan p : plans) {
            if (p.slug != null && products.get(p.slug).size() > 1) {
                p.error("slug", "DUPLICATE_SLUG", "This slug appears more than once in the file");
            }
        }
    }

    /** The template repeats the price in three columns. Guessing which one is the new price is not an option. */
    private static boolean priceColumnsDiffer(RawRow raw) {
        Set<String> distinct = new LinkedHashSet<>();
        for (String key : ImportSheetReader.sourcesOf("price")) {
            String v = plainNumber(raw.get(key));
            if (!v.isEmpty()) {
                try {
                    v = new BigDecimal(v).stripTrailingZeros().toPlainString();
                } catch (NumberFormatException e) {
                    // Not a number: compared as it is written; parse() reports it.
                }
                distinct.add(v);
            }
        }
        return distinct.size() > 1;
    }

    // ----------------------------------------------------------------------- write

    private void write(Plan plan, Lookup lookup, Long actorId) {
        ProductVariant v = plan.variant;
        if (plan.productChanges) {
            productService.update(v.getProduct().getId(), request(plan, lookup));
        }
        if (plan.variantChanges) {
            // Everything but the two prices is sent back as it is; a null weight or tax rate means "keep".
            variantService.saveVariants(v.getProduct().getId(), new VariantSaveRequest(List.of(new VariantItem(
                    v.getId(), null, v.getBarcode(), plan.price, plan.compareAt, v.getCostPrice(), null,
                    null, List.of(), null, null))), actorId);
        }
        if (plan.stock != null) {
            int onHand = inventoryRepository.findByVariantId(v.getId()).orElseThrow().getQtyOnHand();
            inventoryService.adjust(v.getId(),
                    new StockAdjustRequest(plan.stock - onHand, STOCK_REASON, null), actorId);
        }

        // The price and the stock have just been recorded by the services that changed them.
        List<Change> others = plan.changes.stream()
                .filter(c -> !"price".equals(c.field()) && !"stock".equals(c.field())).toList();
        if (!others.isEmpty()) {
            auditService.recordChange(AuditAction.PRODUCT_BULK_UPDATED, "PRODUCT", v.getProduct().getId(), v.getSku(),
                    describe(others, true), describe(others, false), actorId);
        }
    }

    /** The product as it is now, with this row's changes on top. The service replaces lists as a whole. */
    private static ProductUpdateRequest request(Plan plan, Lookup lookup) {
        Product p = plan.variant.getProduct();

        List<TranslationRequest> translations = new ArrayList<>();
        Set<String> locales = new LinkedHashSet<>(p.getTranslations().keySet());
        for (String locale : List.of("ar", "en")) {
            if (plan.texts.keySet().stream().anyMatch(k -> k.endsWith("_" + locale))) {
                locales.add(locale);
            }
        }
        Map<String, String> n = plan.texts;
        for (String locale : locales) {
            ProductTranslation t = p.getTranslations().get(locale);
            translations.add(new TranslationRequest(locale,
                    n.getOrDefault("name_" + locale, t == null ? null : t.getName()),
                    n.getOrDefault("short_" + locale, t == null ? null : t.getShortDescription()),
                    n.getOrDefault("desc_" + locale, t == null ? null : t.getDescription()),
                    n.getOrDefault("meta_title_" + locale, t == null ? null : t.getMetaTitle()),
                    n.getOrDefault("meta_desc_" + locale, t == null ? null : t.getMetaDescription())));
        }

        Map<Long, SpecificationRequest> specs = new LinkedHashMap<>();
        for (ProductAttributeValue s : p.getSpecifications()) {
            Long id = s.getAttribute().getId();
            specs.put(id, new SpecificationRequest(id,
                    s.getAttributeValue() == null ? null : s.getAttributeValue().getId(), s.getValueText()));
        }
        plan.specs.forEach((code, value) -> {
            Long id = lookup.attributeId(code);
            specs.put(id, new SpecificationRequest(id, null, value));
        });

        return new ProductUpdateRequest(
                plan.categoryId != null ? plan.categoryId : p.getCategory().getId(),
                p.getBrand() == null ? null : p.getBrand().getId(),
                plan.slug, translations, p.isFeatured(), p.isNewArrival(), List.copyOf(specs.values()),
                plan.fulfillment, plan.size);
    }

    private static String describe(List<Change> changes, boolean before) {
        return changes.stream()
                .map(c -> c.field() + ": " + abbreviate(before ? c.before() : c.after(), 60))
                .collect(Collectors.joining(" | "));
    }

    // --------------------------------------------------------------------- helpers

    private static BulkUpdateResponse toResponse(List<Plan> plans, boolean applied) {
        int changed = 0;
        int unchanged = 0;
        int errors = 0;
        int warnings = 0;
        List<BulkUpdateResponse.Row> rows = new ArrayList<>();
        for (Plan p : plans) {
            String status;
            if (p.hasErrors()) {
                status = "ERROR";
                errors++;
            } else {
                if (!p.messages.isEmpty()) {
                    warnings++;
                }
                if (p.changes.isEmpty()) {
                    status = "UNCHANGED";
                    unchanged++;
                } else {
                    status = p.messages.isEmpty() ? "CHANGE" : "CHANGE_WARNING";
                    changed++;
                }
            }
            Product product = p.variant == null ? null : p.variant.getProduct();
            rows.add(new BulkUpdateResponse.Row(
                    p.raw.rowNo() == 0 ? null : p.raw.rowNo(), p.raw.seoRowNo(), p.sku,
                    product == null ? null : product.getId(), product == null ? null : product.nameFor("ar"),
                    status, p.hasErrors() ? List.of() : List.copyOf(p.changes), List.copyOf(p.messages)));
        }
        return new BulkUpdateResponse(applied, changed, unchanged, errors, warnings, rows);
    }

    private static boolean sameText(String a, String b) {
        return clean(a).equals(clean(b));
    }

    /** Excel turns line breaks into \n and the reader trims; neither is an edit. */
    private static String clean(String s) {
        return s == null ? "" : s.replace("\r\n", "\n").replace('\u00A0', ' ').trim();
    }

    /** «50» and «50.0» are the same specification. */
    private static boolean sameValue(String a, String b) {
        if (sameText(a, b)) {
            return true;
        }
        try {
            return new BigDecimal(clean(a)).compareTo(new BigDecimal(clean(b))) == 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static String plainNumber(String s) {
        return s == null || s.isEmpty() ? "" : ArabicNormalizer.convertArabicDigits(s)
                .replace(",", "").replace("٬", "").replace("٫", ".").replace(" ", "");
    }

    private static String money(BigDecimal value) {
        return value == null ? null : MoneyUtils.roundForDisplay(value).toPlainString();
    }

    private static String shorten(String s) {
        return s == null || s.isBlank() ? null : abbreviate(s, SHOWN_LENGTH);
    }

    private static String abbreviate(String s, int max) {
        return s == null ? "-" : s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
