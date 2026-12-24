package com.velora.api.gallery.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;

/** One showroom entry as the admin sees it. */
public record AdminGalleryVideoResponse(
        Long id,
        String titleAr,
        String titleEn,
        String descriptionAr,
        String descriptionEn,
        String videoUrl,
        String posterUrl,
        String imageUrl,
        Long categoryId,
        @Schema(description = "The category's Arabic name") String categoryName,
        boolean active,
        int position,
        @Schema(description = "Whether visitors see it: on and with its video or photo") boolean showing,
        OffsetDateTime updatedAt
) {
}
