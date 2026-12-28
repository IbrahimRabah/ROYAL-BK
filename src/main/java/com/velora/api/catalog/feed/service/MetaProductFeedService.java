package com.velora.api.catalog.feed.service;

import com.velora.api.catalog.domain.Category;
import com.velora.api.catalog.domain.Product;
import com.velora.api.catalog.domain.ProductImage;
import com.velora.api.catalog.domain.ProductTranslation;
import com.velora.api.catalog.domain.ProductVariant;
import com.velora.api.catalog.domain.VariantStatus;
import com.velora.api.catalog.label.domain.ProductLabel;
import com.velora.api.catalog.mapper.CatalogMapper;
import com.velora.api.catalog.repository.ProductRepository;
import com.velora.api.catalog.spec.ProductSpecifications;
import com.velora.api.common.storage.StorageService;
import com.velora.api.marketing.service.PriceQuote;
import com.velora.api.marketing.service.PromotionPricingService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriUtils;

/**
 * The product file Meta (Facebook / Instagram) reads on a schedule to fill its catalog: RSS 2.0, one item per
 * variant on sale.
 *
 * <p>{@code g:id} is the SKU because that is what the Meta Pixel sends as {@code content_ids}: change one and the
 * ads stop recognising what visitors looked at. Prices come from {@link PromotionPricingService}, like every page
 * of the store. A draft or archived product is simply absent, which makes Meta delete it; one that sold out stays,
 * marked «out of stock», as Meta asks.
 */
@Service
public class MetaProductFeedService {

    private static final String LOCALE = "ar";
    private static final String STORE = "Royal Iron";
    private static final String NEW_ARRIVAL = "وصل حديثا";
    private static final int MAX_TITLE = 200;
    private static final int MAX_DESCRIPTION = 9_999;
    private static final int MAX_TEXT = 200;
    private static final int MAX_EXTRA_IMAGES = 20;

    private final ProductRepository products;
    private final PromotionPricingService pricing;
    private final CatalogMapper catalogMapper;
    private final StorageService storage;
    private final String siteUrl;

    public MetaProductFeedService(ProductRepository products, PromotionPricingService pricing,
                                  CatalogMapper catalogMapper, StorageService storage,
                                  @Value("${velora.seo.site-url:http://localhost:4200}") String siteUrl) {
        this.products = products;
        this.pricing = pricing;
        this.catalogMapper = catalogMapper;
        this.storage = storage;
        this.siteUrl = siteUrl.endsWith("/") ? siteUrl.substring(0, siteUrl.length() - 1) : siteUrl;
    }

    @Transactional(readOnly = true)
    public String build() {
        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
                .append("<rss version=\"2.0\" xmlns:g=\"http://base.google.com/ns/1.0\">\n<channel>\n");
        tag(xml, "title", STORE);
        tag(xml, "link", siteUrl);
        tag(xml, "description", STORE + " products");
        products.findAll(ProductSpecifications.isVisible(), Sort.by("id")).forEach(p -> appendProduct(xml, p));
        return xml.append("</channel>\n</rss>\n").toString();
    }

    private void appendProduct(StringBuilder xml, Product product) {
        List<ProductVariant> variants = product.getVariants().stream()
                .filter(v -> v.getStatus() == VariantStatus.ACTIVE && v.getArchivedAt() == null)
                .toList();
        Map<Long, PriceQuote> quotes = pricing.quoteAll(variants);
        for (ProductVariant variant : variants) {
            List<String> images = images(product, variant);
            PriceQuote quote = quotes.get(variant.getId());
            // Meta refuses an item that has no picture or no price.
            if (!images.isEmpty() && quote.price().signum() > 0) {
                appendItem(xml, product, variant, quote, images, variants.size() > 1);
            }
        }
    }

    private void appendItem(StringBuilder xml, Product product, ProductVariant variant, PriceQuote quote,
                            List<String> images, boolean grouped) {
        String options = catalogMapper.variantSummary(variant, LOCALE);
        String name = product.nameFor(LOCALE);
        BigDecimal was = quote.compareAtPrice();
        boolean reduced = was != null && was.compareTo(quote.price()) > 0;

        xml.append("<item>\n");
        tag(xml, "g:id", variant.getSku());
        if (grouped) {
            tag(xml, "g:item_group_id", "P" + product.getId());
        }
        tag(xml, "g:title", cut(grouped && options != null ? name + " - " + options : name, MAX_TITLE));
        tag(xml, "g:description", cut(description(product, name), MAX_DESCRIPTION));
        tag(xml, "g:availability", variant.isInStock() ? "in stock" : "out of stock");
        tag(xml, "g:condition", "new");
        tag(xml, "g:price", money(reduced ? was : quote.price()));
        if (reduced) {
            tag(xml, "g:sale_price", money(quote.price()));
        }
        tag(xml, "g:link", siteUrl + "/products/" + UriUtils.encodePathSegment(product.getSlug(), "UTF-8"));
        tag(xml, "g:image_link", images.get(0));
        images.stream().skip(1).limit(MAX_EXTRA_IMAGES).forEach(url -> tag(xml, "g:additional_image_link", url));
        tag(xml, "g:brand", product.getBrand() == null ? STORE : product.getBrand().nameFor(LOCALE));
        tag(xml, "g:product_type", categoryPath(product.getCategory()));
        tag(xml, "g:custom_label_0", labels(product));
        tag(xml, "g:custom_label_1", product.isNewArrival() ? NEW_ARRIVAL : null);
        String colour = variant.getAttributeValues().stream()
                .filter(v -> "COLOR".equals(v.getAttribute().getCode()))
                .map(v -> v.getAttributeValue().nameFor(LOCALE))
                .findFirst()
                .orElseGet(() -> specification(product, "BODY_COLOR"));
        tag(xml, "g:color", cut(colour, MAX_TEXT));
        tag(xml, "g:material", cut(specification(product, "MATERIAL"), MAX_TEXT));
        xml.append("</item>\n");
    }

    /** The variant's own pictures first, then the product's main one and the rest; never another variant's. */
    private List<String> images(Product product, ProductVariant variant) {
        ProductImage main = product.mainImage();
        return product.getImages().stream()
                .filter(i -> i.getVariant() == null || i.getVariant().getId().equals(variant.getId()))
                .sorted(Comparator.comparingInt((ProductImage i) -> i.getVariant() != null ? 0 : i == main ? 1 : 2))
                .map(i -> storage.urlFor(i.getUrl()))
                .filter(Objects::nonNull)
                .toList();
    }

    private static String description(Product product, String name) {
        ProductTranslation t = product.translationFor(LOCALE);
        if (t != null && t.getDescription() != null && !t.getDescription().isBlank()) {
            return t.getDescription();
        }
        return t != null && t.getShortDescription() != null && !t.getShortDescription().isBlank()
                ? t.getShortDescription() : name;
    }

    /** «غرفة النوم > تسريحات»: the store's own sections, so product sets can be built on the same split. */
    private String categoryPath(Category category) {
        return catalogMapper.buildBreadcrumb(category, LOCALE).stream()
                .map(c -> c.name())
                .collect(Collectors.joining(" > "));
    }

    /**
     * The active labels staff gave the product. All in one field, so that a product set is found with «contains» and
     * does not depend on how many other labels a product has.
     */
    private static String labels(Product product) {
        return product.getLabels().stream()
                .filter(ProductLabel::isActive)
                .sorted(Comparator.comparing(ProductLabel::getPosition).thenComparing(ProductLabel::getId))
                .map(l -> l.nameFor(LOCALE).strip())
                .collect(Collectors.joining(" | "));
    }

    private static String specification(Product product, String code) {
        return product.getSpecifications().stream()
                .filter(s -> code.equals(s.getAttribute().getCode()))
                .map(s -> s.displayValue(LOCALE))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    private static String money(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP).toPlainString() + " EGP";
    }

    private static String cut(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max - 1).stripTrailing() + "…";
    }

    private static void tag(StringBuilder xml, String name, String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        xml.append('<').append(name).append('>').append(escape(value.strip())).append("</").append(name).append(">\n");
    }

    /** Also drops the control characters XML forbids: one pasted into a description would break the whole file. */
    private static String escape(String text) {
        return text.replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]", "")
                .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
