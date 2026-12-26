package com.velora.api.catalog.label.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A product under a label, as staff see it")
public record LabelledProductResponse(Long id, String slug, String name, String status, String imageUrl) {
}
