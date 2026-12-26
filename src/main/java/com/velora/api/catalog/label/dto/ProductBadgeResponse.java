package com.velora.api.catalog.label.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A label shown as a badge on the product")
public record ProductBadgeResponse(Long id, String name, String theme) {
}
