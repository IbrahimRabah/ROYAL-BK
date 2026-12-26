package com.velora.api.catalog.label.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A product label as staff see it")
public record AdminProductLabelResponse(
        Long id,
        String nameAr,
        String nameEn,
        String theme,
        boolean active,
        boolean showOnHome,
        boolean showAsBadge,
        int position,
        @Schema(description = "Products that carry it, drafts included, archived ones not") long productCount
) {
}
