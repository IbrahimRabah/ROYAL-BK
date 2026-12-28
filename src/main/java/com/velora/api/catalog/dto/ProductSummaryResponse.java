package com.velora.api.catalog.dto;

import com.velora.api.catalog.domain.FulfillmentType;
import com.velora.api.catalog.domain.ShippingSizeClass;
import com.velora.api.catalog.label.dto.ProductBadgeResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;

/** The product card in a grid. Deliberately small — a category page loads 24 of these. */
@Schema(description = "Product card")
public record ProductSummaryResponse(
        Long id,
        String slug,
        String name,
        String shortDescription,
        String brandName,
        String categorySlug,
        String imageUrl,
        String imageAlt,
        @Schema(description = "Second product image by displayOrder, for hover-swap. "
                + "Null when the product has only one image.")
        String hoverImageUrl,
        @Schema(description = "Lowest active variant price, tax-inclusive")
        BigDecimal minPrice,
        BigDecimal maxPrice,
        @Schema(description = "Struck-through price when discounted")
        BigDecimal compareAtPrice,
        Integer discountPercent,
        boolean inStock,
        @Schema(description = "Shown as 'only 2 left' when low")
        Integer availableQty,
        boolean featured,
        boolean newArrival,
        FulfillmentType fulfillmentType,
        ShippingSizeClass shippingSizeClass,
        @Schema(description = "The piece has to be assembled on delivery")
        boolean requiresAssembly,
        @Schema(description = "Assembly fee PER PIECE, tax-inclusive. Zero when no assembly is needed.")
        BigDecimal assemblyFee,
        @io.swagger.v3.oas.annotations.media.Schema(description = "Average stars of the approved reviews, absent when there are none")
        BigDecimal ratingAvg,
        @io.swagger.v3.oas.annotations.media.Schema(description = "How many approved reviews")
        Integer ratingCount,
        @io.swagger.v3.oas.annotations.media.Schema(description = "When the running promotion that lowers this price ends; absent when none applies")
        java.time.OffsetDateTime saleEndsAt,
        @io.swagger.v3.oas.annotations.media.Schema(description = "The one specification chosen to show on the card (attribute marked showOnCard); absent when none applies")
        SpecificationResponse cardSpec,
        @Schema(description = "The labels shown as badges on the card, in display order; empty when there are none")
        List<ProductBadgeResponse> labels,
        @Schema(description = "SKU of the variant whose price the card shows; absent when none is active")
        String sku
) {
}
