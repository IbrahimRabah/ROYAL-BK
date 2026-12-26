package com.velora.api.catalog.label.dto;

import com.velora.api.catalog.label.domain.LabelTheme;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(description = "Create or replace a product label. Its products are managed separately")
public record ProductLabelSaveRequest(
        @NotBlank(message = "The Arabic name is required") @Size(max = 60) String nameAr,
        @Size(max = 60) String nameEn,
        @NotNull(message = "theme is required") LabelTheme theme,
        @Schema(description = "Defaults to true") Boolean active,
        @Schema(description = "A strip of its products on the home page. Defaults to true") Boolean showOnHome,
        @Schema(description = "A badge on the product card. Defaults to true") Boolean showAsBadge
) {
}
