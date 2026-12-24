package com.velora.api.gallery.dto;

import com.velora.api.catalog.domain.CategoryScope;
import io.swagger.v3.oas.annotations.media.Schema;

/** The category a showroom photo or video leads to. */
public record GalleryCategoryResponse(
        Long id,
        String slug,
        String name,
        @Schema(description = "PRODUCT: a shop category; PORTFOLIO: an architectural work category")
        CategoryScope scope
) {
}
