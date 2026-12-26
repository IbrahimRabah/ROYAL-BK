package com.velora.api.catalog.label.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "An active label, in the language asked for")
public record ProductLabelResponse(
        Long id,
        String name,
        String theme,
        @Schema(description = "Whether the home page has a strip for it") boolean showOnHome
) {
}
