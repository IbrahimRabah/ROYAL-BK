package com.velora.api.gallery.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;

/** One video as the admin sees it. */
public record AdminGalleryVideoResponse(
        Long id,
        String titleAr,
        String titleEn,
        String descriptionAr,
        String descriptionEn,
        String videoUrl,
        String posterUrl,
        boolean active,
        int position,
        @Schema(description = "Whether visitors see it: on and with a video file") boolean showing,
        OffsetDateTime updatedAt
) {
}
